package de.kiwi.framework

import de.kiwi.api.application.command.CommandBus
import de.kiwi.api.application.command.CommandHandler
import de.kiwi.api.application.event.EventBus
import de.kiwi.api.application.event.EventSubscriber
import de.kiwi.api.application.query.QueryBus
import de.kiwi.api.application.service.ClockProvider
import de.kiwi.api.application.service.CommandQueryBus
import de.kiwi.api.application.service.MailSenderService
import de.kiwi.api.application.service.TransactionService
import de.kiwi.api.domain.Command
import de.kiwi.api.domain.DomainEvent
import de.kiwi.api.domain.DomainResult
import de.kiwi.api.domain.UserDescriptor
import de.kiwi.api.schema.QuerySchemaService
import de.kiwi.framework.infrastructure.bus.KiwiBusAutoConfiguration
import de.kiwi.framework.infrastructure.bus.command.BasicCommandBus
import de.kiwi.framework.infrastructure.mail.DisabledMailSenderService
import de.kiwi.framework.infrastructure.mail.KiwiMailAutoConfiguration
import de.kiwi.framework.infrastructure.mail.MailTemplateRenderer
import de.kiwi.framework.infrastructure.mail.MissingMailSenderService
import de.kiwi.framework.infrastructure.mail.template.MustacheMailTemplateRenderer
import de.kiwi.framework.web.*
import de.kiwi.mjml.KiwiMjmlAutoConfiguration
import de.kiwi.mjml.MjmlCompiler
import de.kiwi.mjml.MjmlMailTemplateRenderer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.getBean
import org.springframework.beans.factory.getBeanProvider
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration
import org.springframework.web.servlet.function.RouterFunction
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Wiring tests of the Kiwi auto-configurations.
 * The OpenAPI autoconfiguration is tested by [de.kiwi.framework.web.KiwiOpenApiIntegrationTest].
 */
class KiwiFrameworkAutoConfigurationTest {

    private val contextRunner = WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                DataSourceAutoConfiguration::class.java,
                HibernateJpaAutoConfiguration::class.java,
                TransactionAutoConfiguration::class.java,
                JacksonAutoConfiguration::class.java,
                HttpMessageConvertersAutoConfiguration::class.java,
                WebMvcAutoConfiguration::class.java,
                KiwiFrameworkAutoConfiguration::class.java,
                KiwiBusAutoConfiguration::class.java,
                KiwiMailAutoConfiguration::class.java,
                KiwiWebAutoConfiguration::class.java,
                KiwiManagementSecurityAutoConfiguration::class.java,
                KiwiMjmlAutoConfiguration::class.java,
            ),
        )
        .withPropertyValues("spring.datasource.url=jdbc:h2:mem:framework-autoconfiguration-test")

    @Test
    fun clockZoneAcceptsRegionIdsAndOffsets() {
        contextRunner
            .withPropertyValues("kiwi.clock.zone=Europe/Berlin", "kiwi.clock.fixed=2026-07-01T12:00:00")
            .run { context ->
                val clockProvider = context.getBean<ClockProvider>()
                val clock = clockProvider.clock()
                assertThat(clock.zone).isEqualTo(ZoneId.of("Europe/Berlin"))
                assertThat(clock.instant()).isEqualTo(Instant.parse("2026-07-01T10:00:00Z"))
            }
        contextRunner
            .withPropertyValues("kiwi.clock.zone=+02:00")
            .run { context ->
                assertThat(context.getBean<ClockProvider>().clock().zone).isEqualTo(ZoneOffset.ofHours(2))
            }
    }

    @Test
    fun registersFrameworkBeans() {
        contextRunner.run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context).hasSingleBean(QuerySchemaService::class.java)
            assertThat(context).hasSingleBean(TransactionService::class.java)
            assertThat(context).hasSingleBean(EventBus::class.java)
            assertThat(context).hasBean("commandBus")
            assertThat(context).hasBean("queryBus")
            assertThat(context).hasSingleBean(CommandQueryBus::class.java)
            assertThat(context).hasSingleBean(MailSenderService::class.java)
            assertThat(context).hasSingleBean(KiwiControllerAdvice::class.java)
            assertThat(context).hasSingleBean(GenericEntityMethodHandler::class.java)
            assertThat(context).hasSingleBean(AnalyticalReportMethodHandler::class.java)
            assertThat(context).hasBean("genericEntityRouter")
            assertThat(context).hasBean("analyticalReportRouter")
            assertThat(context).doesNotHaveBean(KiwiManagementSecurityAutoConfiguration::class.java)
        }
    }

    @Test
    fun mjmlRendererIsOnlyConfiguredWithMailEnabled() {
        contextRunner.run { context ->
            assertThat(context).hasSingleBean(MjmlCompiler::class.java)
        }
        // The JS engine of the MJML compiler isn't started if e-mails are disabled
        contextRunner
            .withPropertyValues("kiwi.mail.enabled=false")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(MjmlCompiler::class.java)
            }
    }

    @Test
    fun mailWithoutJavaMailIsNotSent() {
        contextRunner
            .withClassLoader(FilteredClassLoader("org.springframework.mail"))
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.getBean<MailSenderService>()).isSameAs(MissingMailSenderService)
            }
        contextRunner
            .withClassLoader(FilteredClassLoader("org.springframework.mail"))
            .withPropertyValues("kiwi.mail.enabled=false")
            .run { context ->
                assertThat(context.getBean<MailSenderService>()).isInstanceOf(DisabledMailSenderService::class.java)
            }
    }

    @Test
    fun handlersAndSubscribersCanDependOnTheBuses() {
        // Previously, the buses registered handlers while being created: A dependency on a bus was a circular reference
        contextRunner
            .withBean(DispatchingCommandHandler::class.java)
            .withBean(DispatchingEventSubscriber::class.java)
            .withBean(FollowUpCommandHandler::class.java)
            .run { context ->
                assertThat(context).hasNotFailed()
                context.getBean<CommandBus>().submit(BusTestCommand(), UserDescriptor.SYSTEM)
                assertThat(context.getBean<FollowUpCommandHandler>().handled).isEqualTo(1)
            }
    }

    @Test
    fun beansCanBeReplaced() {
        val customCommandBus = BasicCommandBus(enableCaching = false)
        contextRunner
            .withBean(CommandBus::class.java, { customCommandBus })
            .run { context ->
                assertThat(context).hasNotFailed()
                // The custom bean replaces the Kiwi bean, both are named after their type
                assertThat(context.getBean("commandBus")).isSameAs(customCommandBus)
            }
    }

    @Test
    fun busesAreUniqueByType() {
        contextRunner.run { context ->
            assertThat(context).hasNotFailed()
            // CommandQueryBus implements CommandBus and QueryBus as well, the actual buses are primary
            assertThat(context.getBean<CommandBus>()).isSameAs(context.getBean("commandBus"))
            assertThat(context.getBean<QueryBus>()).isSameAs(context.getBean("queryBus"))
            assertThat(context.getBean<EventBus>()).isSameAs(context.getBean("eventBus"))
            assertThat(context).hasSingleBean(CommandQueryBus::class.java)
        }
    }

    @Test
    fun replacedBusMustBePrimary() {
        val customCommandBus = BasicCommandBus(enableCaching = false)
        contextRunner
            .withBean(CommandBus::class.java, { customCommandBus }, { it.isPrimary = true })
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.getBean<CommandBus>()).isSameAs(customCommandBus)
            }
    }

    @Test
    fun webLayerCanBeDisabled() {
        contextRunner
            .withPropertyValues("kiwi.web.enabled=false")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(KiwiRouteHelper::class.java)
                assertThat(context).doesNotHaveBean(KiwiControllerAdvice::class.java)
                assertThat(context).doesNotHaveBean(RouterFunction::class.java)
                assertThat(context).hasSingleBean(CommandQueryBus::class.java)
            }
    }

    @Test
    fun mailTemplateRenderersAreOrdered() {
        contextRunner.run { context ->
            val renderers = context.getBeanProvider<MailTemplateRenderer>().orderedStream().toList()
            assertThat(renderers).hasExactlyElementsOfTypes(
                MustacheMailTemplateRenderer::class.java,
                MjmlMailTemplateRenderer::class.java,
            )
        }
    }

    @Test
    fun mjmlRendererCanBeDisabled() {
        contextRunner
            .withPropertyValues("kiwi.mail.mjml.enabled=false")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(MjmlMailTemplateRenderer::class.java)
                assertThat(context).hasSingleBean(MustacheMailTemplateRenderer::class.java)
            }
    }
}

private class BusTestCommand : Command<Unit>()
private class BusTestEvent : DomainEvent() {
    override val details = Unit
}

private class FollowUpCommand : Command<Unit>()

/** Command handler depending on the CommandQueryBus, which depends on the command bus registering the handler */
private class DispatchingCommandHandler(private val bus: CommandQueryBus) : CommandHandler<BusTestCommand, Unit> {
    override fun handle(command: BusTestCommand, user: UserDescriptor) = DomainResult.events(BusTestEvent())
}

/** Event subscriber submitting a follow-up command to the command bus, which depends on the event bus */
private class DispatchingEventSubscriber(private val commandBus: CommandBus) : EventSubscriber<BusTestEvent> {
    override fun handle(event: BusTestEvent, user: UserDescriptor): DomainResult<Unit> {
        return commandBus.submit(FollowUpCommand(), user)
    }
}

private class FollowUpCommandHandler : CommandHandler<FollowUpCommand, Unit> {
    var handled = 0
    override fun handle(command: FollowUpCommand, user: UserDescriptor) = DomainResult { _ -> handled++; Unit }
}
