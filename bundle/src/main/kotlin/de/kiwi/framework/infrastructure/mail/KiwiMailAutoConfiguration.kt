package de.kiwi.framework.infrastructure.mail

import de.kiwi.api.application.service.MailSenderService
import de.kiwi.api.util.slf4j
import de.kiwi.framework.KiwiFrameworkProperties
import de.kiwi.framework.infrastructure.mail.template.ResourceMailTemplateProvider
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.core.io.ResourceLoader
import org.springframework.mail.javamail.JavaMailSender

private val log = slf4j<KiwiMailAutoConfiguration>()

/** Spring class of the optional JavaMail support (`spring-boot-starter-mail`) */
private const val JAVA_MAIL_SENDER_CLASS = "org.springframework.mail.javamail.JavaMailSender"

/**
 * Autoconfiguration of the Kiwi [MailSenderService], rendering e-mail templates using all available
 * [MailTemplateRenderer] beans, and sending them using the Spring [JavaMailSender].
 *
 * JavaMail is an optional dependency (`spring-boot-starter-mail`): Without it, e-mails can't be sent, which is logged
 * as a warning at startup if e-mails are enabled (`kiwi.mail.enabled`).
 */
@AutoConfiguration(afterName = ["org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration"])
@EnableConfigurationProperties(KiwiFrameworkProperties::class)
@Import(MustacheMailTemplateRendererConfiguration::class)
class KiwiMailAutoConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = [JAVA_MAIL_SENDER_CLASS])
    internal class JavaMailSenderServiceConfiguration(
        private val props: KiwiFrameworkProperties,
        private val resourceLoader: ResourceLoader,
    ) {
        @Bean
        @ConditionalOnMissingBean
        fun mailSenderService(
            javaMailSenderProvider: ObjectProvider<JavaMailSender>,
            mailTemplateRendererProvider: ObjectProvider<MailTemplateRenderer>,
        ): MailSenderService {
            if (!props.mail.enabled) {
                return DisabledMailSenderService(props.mail)
            }

            val javaMailSender = javaMailSenderProvider.ifAvailable
                ?: return MissingMailSenderService

            val senderAdapter = createSenderAdapter(javaMailSender)
            val templateRenderer = createTemplateRenderer(mailTemplateRendererProvider)
            val templateProvider = ResourceMailTemplateProvider(resourceLoader, props.mail.templateCharset)

            return SpringMailSenderService(
                sender = senderAdapter,
                provider = templateProvider,
                renderer = templateRenderer,
                config = props.mail,
            )
        }

        private fun createSenderAdapter(javaMailSender: JavaMailSender): MailSenderAdapter {
            return MailSenderAdapter.Delegate(
                buildList {
                    if (props.mail.sendToJavaMail) add(MailSenderAdapter.SpringJavaMail(javaMailSender))
                    if (props.mail.sendToConsole) add(MailSenderAdapter.Console(javaMailSender))
                },
            )
        }

        private fun createTemplateRenderer(
            rendererProvider: ObjectProvider<MailTemplateRenderer>,
        ): MailTemplateRenderer {
            val renderers = rendererProvider.orderedStream().toList()
            if (renderers.isEmpty()) {
                log.warn("No MailTemplateRenderer available, e-mail templates are sent without rendering")
            }

            val pipelineDescription = renderers.joinToString(
                separator = " -> ",
                prefix = "(template) -> ",
                postfix = " -> (message)",
            ) { renderer -> renderer.identifier }

            log.info("Using MailTemplateRenderer pipeline: $pipelineDescription")

            return MailTemplateRenderer.pipeline(renderers)
        }
    }

    /** Without JavaMail on the classpath, e-mails can't be sent */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnMissingClass(JAVA_MAIL_SENDER_CLASS)
    internal class MissingJavaMailConfiguration(private val props: KiwiFrameworkProperties) {
        @Bean
        @ConditionalOnMissingBean
        fun mailSenderService(): MailSenderService {
            if (!props.mail.enabled) {
                return DisabledMailSenderService(props.mail)
            }
            log.warn(
                "E-mails are enabled (kiwi.mail.enabled=true), but can't be sent without JavaMail:" +
                        " Add spring-boot-starter-mail to the application's dependencies," +
                        " or disable e-mails",
            )
            return MissingMailSenderService
        }
    }
}
