package de.kiwi.mjml

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.InitializingBean
import org.springframework.core.io.Resource
import java.io.Closeable
import java.time.Duration
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.measureTimedValue
import org.graalvm.polyglot.Context as JsContext
import org.graalvm.polyglot.Engine as JsEngine
import org.graalvm.polyglot.PolyglotException as JsException
import org.graalvm.polyglot.Source as JsSource
import org.graalvm.polyglot.Value as JsValue
import org.graalvm.polyglot.proxy.ProxyExecutable as JsExecutable
import org.graalvm.polyglot.proxy.ProxyObject as JsObject

private val log = LoggerFactory.getLogger(JsMjmlCompiler::class.java)!!

/**
 * Compiles MJML using a pool of worker threads, each owning a JS context with the MJML compiler loaded.
 * JS contexts are single-threaded, so compile-requests are queued and processed by the next idle worker.
 * Workers load the MJML compiler in the background, so the application startup is not blocked;
 * requests submitted in the meantime stay queued until the first worker is ready.
 * A compilation running longer than the [compileTimeout] (e.g. a pathological template) is interrupted, so it doesn't
 * block its worker.
 */
internal class JsMjmlCompiler(
    private val jsResource: Resource,
    private val fonts: Map<String, String>,
    private val poolSize: Int = 1,
    private val shutdownTimeout: Duration = Duration.ofSeconds(5),
    private val compileTimeout: Duration = Duration.ofSeconds(10),
) : MjmlCompiler, InitializingBean, Closeable {

    /** Job compiling an MJML template, picked up by a [Worker] */
    private class CompileJob(val mjml: String) {
        /** Completes with the worker executing the job, once it has been picked up */
        val started = CompletableFuture<Worker>()

        /** Completes with the compilation result, once the MJML template has been compiled */
        val result = CompletableFuture<String>()
    }

    /** JS context of a worker thread, and the [job][CompileJob] it is executing, guarded by the worker itself */
    private class Worker(val context: JsContext) {
        @JvmField
        @Volatile
        var currentJob: CompileJob? = null

        inline fun acceptJob(job: CompileJob, execute: () -> String) {
            try {
                synchronized(this) { currentJob = job }
                job.started.complete(this)
                job.result.complete(execute())
            } catch (ex: Exception) {
                job.result.completeExceptionally(ex)
            } finally {
                synchronized(this) { currentJob = null }
            }
        }
    }

    private val jobs = LinkedBlockingQueue<CompileJob>()
    private val activeWorkers = AtomicInteger()

    // Set once no worker is able to process jobs anymore, i.e. all failed to load or the compiler was closed
    private val failure = AtomicReference<MjmlException>()

    // The engine is shared by all contexts of the pool, so the MJML compiler source is only parsed once
    private lateinit var engine: JsEngine
    private lateinit var source: JsSource
    private lateinit var workers: List<Thread>

    override fun afterPropertiesSet() {
        check(poolSize >= 1) { "MJML compiler pool size must be at least 1, but was $poolSize" }

        engine = JsEngine
            .newBuilder("js")
            .option("engine.WarnInterpreterOnly", "false")
            .build()

        source = JsSource
            .newBuilder("js", jsResource.getContentAsString(Charsets.UTF_8), jsResource.filename ?: "mjml.js")
            .build()

        log.info("Loading MJML compiler from $jsResource with $poolSize worker(s) ...")
        activeWorkers.set(poolSize) // Number of active workers can't grow throughout compiler lifetime
        workers = List(poolSize) { index ->
            Thread.ofPlatform()
                .name("mjml-compiler-$index")
                .daemon()
                .start(::runWorker)
        }
    }

    override fun close() {
        if (!::workers.isInitialized) return

        // Set failure to be thrown if compilation is attempted after this point
        setFailure(MjmlException("MJML compiler has been closed"))

        // Idle workers stop immediately, busy workers stop after completing their current job
        workers.forEach(Thread::interrupt)
        workers.forEach { it.join(shutdownTimeout.toMillis()) }

        // Cancels any execution of workers, which did not stop in time
        engine.close(/* cancelIfExecuting = */ true)
    }

    override fun compile(mjml: String): String {
        val job = CompileJob(mjml)
        jobs.put(job)

        // Jobs queued after the last worker has stopped would never be processed
        failure.get()?.let { failPendingJobs(it) }

        try {
            // Wait for a worker to pick up the job (e.g. while the compiler is loaded at startup), then for its result
            val worker = job.started.get()
            try {
                val timeoutMillis = compileTimeout.toMillis()
                return job.result.get(timeoutMillis, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                interruptJob(worker, job)
                throw MjmlException("MJML compilation timed out after $compileTimeout")
            }
        } catch (ex: ExecutionException) {
            val cause = ex.cause
            throw cause as? MjmlException ?: MjmlException(cause?.message ?: cause.toString(), cause)
        } catch (ex: InterruptedException) {
            jobs.remove(job)
            Thread.currentThread().interrupt()
            throw MjmlException("Interrupted while waiting for MJML compilation", ex)
        }
    }

    /**
     * Interrupt the execution of the [job] by the [worker], if it is still executing it: The worker's context stays
     * usable for the next jobs. The worker can't switch to another job meanwhile, as it is locked.
     */
    private fun interruptJob(worker: Worker, job: CompileJob) {
        synchronized(worker) {
            if (worker.currentJob !== job) return
            try {
                worker.context.interrupt(Duration.ofSeconds(5))
            } catch (ex: TimeoutException) {
                log.error("Interrupting MJML compilation timed out: {}", ex.message)
            }
        }
    }

    private fun runWorker() {
        val workerName = Thread.currentThread().name
        try {
            JsContext.newBuilder("js").engine(engine).build().use { context ->
                val (mjml2html, loadTime) = measureTimedValue { loadCompiler(context) }
                log.debug("Finished loading MJML compiler (worker '{}') in {}", workerName, loadTime)

                val worker = Worker(context)
                while (true) {
                    val job = jobs.take()
                    if (job.result.isDone) continue
                    worker.acceptJob(job) {
                        executeCompilation(mjml2html, job.mjml)
                    }
                }
            }
        } catch (_: InterruptedException) {
            // Worker has been stopped by close()
        } catch (ex: Exception) {
            // Log exception unless the compiler itself is in failure state
            if (failure.get() == null) {
                log.error("MJML compiler worker '$workerName' failed", ex)
            }
        } finally {
            // Put compiler into failure state once no workers are available
            if (activeWorkers.decrementAndGet() == 0) {
                setFailure(MjmlException("No MJML compiler worker available, see log for details"))
            }
        }
    }

    private fun loadCompiler(context: JsContext): JsValue {
        context.eval("js", "var window = globalThis;")
        context.eval(source)
        return context.eval("js", "MJML.mjml2html")
    }

    private fun executeCompilation(mjml2html: JsValue, mjml: String): String {
        try {
            val fontsProxy = JsObject.fromMap(fonts)
            val optionsProxy = JsObject.fromMap(mapOf("fonts" to fontsProxy))

            // Since MJML 5, mjml2html returns a Promise, which settles synchronously because GraalJS
            // drains its job queue before control returns to the host
            val promise = mjml2html.execute(mjml, optionsProxy)
            var result: JsValue? = null
            var error: JsValue? = null
            promise.invokeMember(
                "then",
                JsExecutable { args -> result = args.first(); null },
                JsExecutable { args -> error = args.first(); null },
            )

            error?.let { throw MjmlException(it.toString()) }
            val html = checkNotNull(result) { "MJML compilation did not settle synchronously" }
            return html.getMember("html").asString()
        } catch (ex: JsException) {
            throw MjmlException(ex.message ?: "JsException", ex)
        }
    }

    private fun setFailure(exception: MjmlException) {
        failure.compareAndSet(null, exception)
        failPendingJobs(failure.get())
    }

    private fun failPendingJobs(exception: MjmlException) {
        // Poll and fail pending jobs repeatedly until queue is empty
        generateSequence { jobs.poll() }.forEach { job ->
            job.started.completeExceptionally(exception)
            job.result.completeExceptionally(exception)
        }
    }
}
