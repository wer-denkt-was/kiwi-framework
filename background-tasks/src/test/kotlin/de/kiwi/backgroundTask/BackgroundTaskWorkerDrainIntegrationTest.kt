package de.kiwi.backgroundTask

import de.kiwi.api.application.service.BackgroundTaskService
import de.kiwi.api.backgroundTask.BackgroundTaskStatus
import de.kiwi.backgroundTask.application.BackgroundTaskWorkerBean
import de.kiwi.backgroundTask.application.messaging.BackgroundTaskMessage.StatusChanged
import de.kiwi.backgroundTask.infrastructure.TestBackgroundTaskMessaging
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.annotation.DirtiesContext
import java.time.Duration

/**
 * Shutdown of a worker draining the tasks it hasn't started yet, as requested for queues redelivering the unfinished
 * tasks of a shut-down worker (e.g. RabbitMQ): The drained tasks are neither started nor rejected.
 * A single worker executing one task at a time, with the local queue, so a second task waits in its executor.
 */
@SpringBootTest(
    classes = [BackgroundTaskTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = [
        "spring.datasource.url=jdbc:tc:mariadb:12.3:///background_tasks",
        "spring.liquibase.change-log=classpath:db/changelog/db.background-tasks-master.xml",
        "spring.jpa.hibernate.ddl-auto=validate",
        "kiwi.background-task.queue.provider=local",
        "kiwi.background-task.worker.enabled=true",
        "kiwi.background-task.worker.instances[0].include-categories=default",
    ],
)
@DirtiesContext
class BackgroundTaskWorkerDrainIntegrationTest {
    private val testUser = TestUserDescriptor("Test User")
    private val timeout = Duration.ofSeconds(5)

    @Autowired
    lateinit var backgroundTaskService: BackgroundTaskService

    @Autowired
    lateinit var backgroundTaskMessaging: TestBackgroundTaskMessaging

    @Autowired
    lateinit var worker: BackgroundTaskWorkerBean

    @Autowired
    lateinit var taskInvocations: TaskInvocations

    @Test
    fun tasksNotStartedYetAreDrainedOnShutdown() {
        val running = backgroundTaskService.launch(ExampleTaskRequest("Running", delayMs = 1000), testUser)
        backgroundTaskMessaging.awaitMessage<StatusChanged.Started>(timeout, running.taskHandle).join()
        val waiting = backgroundTaskService.launch(ExampleTaskRequest("Waiting", delayMs = 0), testUser)

        worker.shutdown(timeout, drainNotStarted = true)

        // The running task finished, the waiting task has neither been started nor rejected (failed)
        backgroundTaskMessaging.awaitMessage<StatusChanged.Completed>(timeout, running.taskHandle).join()
        assertEquals(BackgroundTaskStatus.Completed, backgroundTaskService.lookupDetails(running.taskHandle)?.status)
        assertEquals(BackgroundTaskStatus.Launched, backgroundTaskService.lookupDetails(waiting.taskHandle)?.status)
        assertTrue(taskInvocations.methodsFor(waiting.taskHandle).isEmpty())
        assertTrue(backgroundTaskMessaging.messagesFor(waiting.taskHandle).isEmpty())
    }
}
