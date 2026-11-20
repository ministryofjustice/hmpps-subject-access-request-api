package uk.gov.justice.digital.hmpps.subjectaccessrequestapi.services

import com.slack.api.methods.request.chat.ChatPostMessageRequest
import com.slack.api.methods.response.chat.ChatPostMessageResponse
import com.slack.api.model.block.ContextBlock
import com.slack.api.model.block.DividerBlock
import com.slack.api.model.block.HeaderBlock
import com.slack.api.model.block.SectionBlock
import com.slack.api.model.block.composition.MarkdownTextObject
import com.slack.api.model.block.composition.PlainTextObject
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.mock
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.subjectaccessrequestapi.client.SlackApiClient
import uk.gov.justice.digital.hmpps.subjectaccessrequestapi.config.RequestTimeoutAlertConfiguration
import uk.gov.justice.digital.hmpps.subjectaccessrequestapi.controllers.entity.RendererServiceFailureType
import uk.gov.justice.digital.hmpps.subjectaccessrequestapi.models.HealthStatusType
import uk.gov.justice.digital.hmpps.subjectaccessrequestapi.models.RenderStatus
import uk.gov.justice.digital.hmpps.subjectaccessrequestapi.models.RequestServiceDetail
import uk.gov.justice.digital.hmpps.subjectaccessrequestapi.models.ServiceCategory
import uk.gov.justice.digital.hmpps.subjectaccessrequestapi.models.ServiceConfiguration
import uk.gov.justice.digital.hmpps.subjectaccessrequestapi.models.SubjectAccessRequest
import uk.gov.justice.digital.hmpps.subjectaccessrequestapi.models.TemplateVersion
import uk.gov.justice.digital.hmpps.subjectaccessrequestapi.models.TemplateVersionHealthStatus
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

class SlackNotificationServiceTest {

  private val slackClient: SlackApiClient = mock()
  private val chatPostMessageResponse: ChatPostMessageResponse = mock()
  private val rendererServiceCallFailedAlertLimiter: RendererServiceCallFailedAlertLimiter = mock()

  private val serviceConfig: ServiceConfiguration = ServiceConfiguration(
    serviceName = "TestService",
    label = "Test",
    url = "http://localhost:8080",
    enabled = true,
    templateMigrated = true,
    category = ServiceCategory.PRISON,
    teamSlackChannelId = "team-channel-01",
  )

  private val serviceConfigWithoutTeamChannel: ServiceConfiguration = ServiceConfiguration(
    serviceName = "OtherService",
    label = "Other",
    url = "http://localhost:8081",
    enabled = true,
    templateMigrated = true,
    category = ServiceCategory.PRISON,
  )

  private val serviceConfigComplete: ServiceConfiguration = ServiceConfiguration(
    serviceName = "CompleteService",
    label = "Complete",
    url = "http://localhost:8082",
    enabled = true,
    templateMigrated = true,
    category = ServiceCategory.PRISON,
    teamSlackChannelId = "team-channel-02",
  )

  private val t1: TemplateVersionHealthStatus = TemplateVersionHealthStatus(
    serviceConfiguration = serviceConfig,
    status = HealthStatusType.UNHEALTHY,
    lastModified = Instant.parse("2026-01-22T14:30:00Z"),
  )

  private val t2: TemplateVersionHealthStatus = TemplateVersionHealthStatus(
    serviceConfiguration = serviceConfigWithoutTeamChannel,
    status = HealthStatusType.UNHEALTHY,
    lastModified = Instant.parse("2026-01-22T15:45:00Z"),
  )

  private val templateVersion = TemplateVersion(
    serviceConfiguration = serviceConfig,
    version = 1,
  )

  private val timedOutSarBase = SubjectAccessRequest(
    sarCaseReferenceNumber = "SAR123",
    services = mutableListOf(),
  )

  private val timedOutSar = timedOutSarBase.addServices(
    RequestServiceDetail(
      subjectAccessRequest = timedOutSarBase,
      serviceConfiguration = serviceConfig,
      renderStatus = RenderStatus.PENDING,
    ),
  )

  private val timedOutSarWithCompletedServiceBase = SubjectAccessRequest(
    sarCaseReferenceNumber = "SAR456",
    services = mutableListOf(),
  )

  private val timedOutSarWithCompletedService = timedOutSarWithCompletedServiceBase.addServices(
    RequestServiceDetail(
      subjectAccessRequest = timedOutSarWithCompletedServiceBase,
      serviceConfiguration = serviceConfigComplete,
      renderStatus = RenderStatus.COMPLETE,
    ),
    RequestServiceDetail(
      subjectAccessRequest = timedOutSarWithCompletedServiceBase,
      serviceConfiguration = serviceConfig,
      renderStatus = RenderStatus.ERRORED,
    ),
  )

  private val slackNotificationService = createSlackNotificationService()

  private fun createSlackNotificationService(
    templateErrorRecipients: List<String> = listOf("test-channel-01"),
    environmentName: String = "test",
    templateHealthTeamNotificationsEnabled: Boolean = true,
    templateRegisteredTeamNotificationsEnabled: Boolean = true,
    serviceSuspendedTeamNotificationsEnabled: Boolean = true,
    serviceUnsuspendedTeamNotificationsEnabled: Boolean = true,
    reportsTimedOutTeamNotificationsEnabled: Boolean = true,
    serviceCallFailedTeamNotificationsEnabled: Boolean = true,
  ) = SlackNotificationService(
    devHelpChannelId = "666",
    templateErrorRecipients = templateErrorRecipients,
    environmentName = environmentName,
    templateHealthTeamNotificationsEnabled = templateHealthTeamNotificationsEnabled,
    templateRegisteredTeamNotificationsEnabled = templateRegisteredTeamNotificationsEnabled,
    serviceSuspendedTeamNotificationsEnabled = serviceSuspendedTeamNotificationsEnabled,
    serviceUnsuspendedTeamNotificationsEnabled = serviceUnsuspendedTeamNotificationsEnabled,
    reportsTimedOutTeamNotificationsEnabled = reportsTimedOutTeamNotificationsEnabled,
    serviceCallFailedTeamNotificationsEnabled = serviceCallFailedTeamNotificationsEnabled,
    rendererServiceCallFailedAlertLimiter = rendererServiceCallFailedAlertLimiter,
    requestTimeoutAlertConfiguration = RequestTimeoutAlertConfiguration(3, ChronoUnit.MINUTES, 30),
    slackApiClient = slackClient,
  )

  @Test
  fun `should send backlog threshold alerts only to the dev help channel`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>())).thenReturn(chatPostMessageResponse)
    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendBacklogThresholdAlert(backlogSize = 101, threshold = 100)

    verify(slackClient).chatPostMessage(messageCaptor.capture())
    val message = messageCaptor.firstValue
    assertThat(message.channel).isEqualTo("666")
    assertThat((message.blocks[0] as HeaderBlock).text.text).contains("Backlog Too Large")
    assertThat((message.blocks[1] as SectionBlock).text.text)
      .isEqualTo("Pending requests: 101\nAlert threshold: 100")
    assertThat(((message.blocks[2] as ContextBlock).elements.single() as MarkdownTextObject).text)
      .isEqualTo("Environment: *test*")
  }

  @Test
  fun `should send Document API failure alerts only to the dev help channel`() {
    val documentId = UUID.randomUUID()
    val operation = "GET /documents/{id}/file"
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>())).thenReturn(chatPostMessageResponse)
    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendDocumentApiCallFailedAlert(operation, documentId)

    verify(slackClient).chatPostMessage(messageCaptor.capture())
    val message = messageCaptor.firstValue
    assertThat(message.channel).isEqualTo("666")
    assertThat((message.blocks[1] as SectionBlock).text.text)
      .isEqualTo("Operation: $operation\nDocument ID: $documentId")
  }

  @Test
  fun `should not propagate a Slack transport failure when alerting about Document API failures`() {
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>())).thenThrow(IOException("Slack unavailable"))

    slackNotificationService.sendDocumentApiCallFailedAlert("DELETE /documents/{id}/purge", UUID.randomUUID())

    verify(slackClient).chatPostMessage(any<ChatPostMessageRequest>())
  }

  @Test
  fun `should send expected Slack message`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)

    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendTemplateHealthAlert(listOf(t1))

    verify(slackClient, times(2))
      .chatPostMessage(messageCaptor.capture())

    assertThat(messageCaptor.allValues).hasSize(2)
    assertThat(messageCaptor.allValues.map { it.channel }).containsExactly(
      "test-channel-01",
      "team-channel-01",
    )

    val actual = messageCaptor.firstValue
    assertThat(actual.channel).isEqualTo("test-channel-01")
    assertThat(actual.blocks).hasSize(5)

    assertThat(actual.blocks[0]).isInstanceOf(HeaderBlock::class.java)
    assertThat((actual.blocks[0] as HeaderBlock).text).isNotNull
    assertThat((actual.blocks[0] as HeaderBlock).text.text)
      .isEqualTo("Subject Access Request: Template Health Check Failures :thermometer:")

    assertThat(actual.blocks[1]).isInstanceOf(SectionBlock::class.java)
    assertThat((actual.blocks[1] as SectionBlock).text).isNotNull
    assertThat((actual.blocks[1] as SectionBlock).text.text)
      .isEqualTo("One or more Subject Access Request Template Version Health Checks are failing")
    assertThat((actual.blocks[1] as SectionBlock).fields).hasSize(4)
    assertThat((actual.blocks[1] as SectionBlock).fields[0].text).isEqualTo("*Service*")
    assertThat((actual.blocks[1] as SectionBlock).fields[1].text).isEqualTo("*First detected*")
    assertThat((actual.blocks[1] as SectionBlock).fields[2].text).isEqualTo("Test (TestService)")
    assertThat((actual.blocks[1] as SectionBlock).fields[3].text).isEqualTo("22/01/2026 14:30:00")

    assertThat(actual.blocks[2]).isInstanceOf(SectionBlock::class.java)
    assertThat((actual.blocks[2] as SectionBlock).text).isNotNull
    assertThat((actual.blocks[2] as SectionBlock).text.text)
      .isEqualTo(":warning:  *All Subject Request Reports* requesting data from one of more of these services will be suspended until the template health issue is resolved. :warning:")

    assertThat(actual.blocks[3]).isInstanceOf(DividerBlock::class.java)

    assertThat(actual.blocks[4]).isInstanceOf(ContextBlock::class.java)
    assertThat((actual.blocks[4] as ContextBlock).elements).hasSize(2)
    assertThat(((actual.blocks[4] as ContextBlock).elements[0] as MarkdownTextObject).text)
      .isEqualTo("Please contact <#666> if you require guidance or assistance debugging this issue.")
    assertThat(((actual.blocks[4] as ContextBlock).elements[1] as MarkdownTextObject).text)
      .isEqualTo("Environment: *test*")
  }

  @Test
  fun `should send alerts to global and team slack channels`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendTemplateHealthAlert(listOf(t1, t2))

    verify(slackClient, times(2))
      .chatPostMessage(messageCaptor.capture())

    assertThat(messageCaptor.allValues.map { it.channel }).containsExactlyInAnyOrder(
      "test-channel-01",
      "team-channel-01",
    )
  }

  @Test
  fun `should send alerts to team slack channel when there are no global recipients`() {
    val service = createSlackNotificationService(templateErrorRecipients = emptyList())

    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    service.sendTemplateHealthAlert(listOf(t1))

    verify(slackClient, times(1))
      .chatPostMessage(messageCaptor.capture())

    assertThat(messageCaptor.firstValue.channel).isEqualTo("team-channel-01")
  }

  @Test
  fun `should send template registered alert to global and team slack channels`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendNewTemplateVersionAlert(templateVersion)

    verify(slackClient, times(2))
      .chatPostMessage(messageCaptor.capture())

    assertThat(messageCaptor.allValues.map { it.channel }).containsExactlyInAnyOrder(
      "test-channel-01",
      "team-channel-01",
    )
  }

  @Test
  fun `should send timed out alert to global and team slack channels`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendReportsTimedOutAlert(listOf(timedOutSar))

    verify(slackClient, times(2))
      .chatPostMessage(messageCaptor.capture())

    assertThat(messageCaptor.allValues.map { it.channel }).containsExactlyInAnyOrder(
      "test-channel-01",
      "team-channel-01",
    )
    messageCaptor.allValues.forEach { message ->
      assertThat((message.blocks[1] as SectionBlock).text.text)
        .isEqualTo("Warning: 1 requests updated to status 'Errored' after not completing within the processing threshold: '3 Minutes'")
    }
  }

  @Test
  fun `should include the number of timed out requests and configured threshold in the alert`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>())).thenReturn(chatPostMessageResponse)
    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendReportsTimedOutAlert(listOf(timedOutSar, timedOutSarWithCompletedService))

    verify(slackClient, times(2)).chatPostMessage(messageCaptor.capture())
    messageCaptor.allValues.forEach { message ->
      assertThat((message.blocks[1] as SectionBlock).text.text)
        .isEqualTo("Warning: 2 requests updated to status 'Errored' after not completing within the processing threshold: '3 Minutes'")
    }
  }

  @Test
  fun `should send overdue alert to global and incomplete service Slack channels`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendReportsOverdueAlert(listOf(timedOutSarWithCompletedService), "3 HOURS")

    verify(slackClient, times(2)).chatPostMessage(messageCaptor.capture())
    assertThat(messageCaptor.allValues.map { it.channel }).containsExactlyInAnyOrder(
      "test-channel-01",
      "team-channel-01",
    )
    assertThat(messageCaptor.allValues.map { it.channel }).doesNotContain("team-channel-02")

    val message = messageCaptor.firstValue
    assertThat((message.blocks[1] as SectionBlock).text.text).contains("within 3 HOURS")
    assertThat((message.blocks[1] as SectionBlock).fields[2].text).isEqualTo("SAR456")
  }

  @Test
  fun `should use a non-empty service field when overdue requests have no incomplete services`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)
    val noServices = SubjectAccessRequest(sarCaseReferenceNumber = "SAR-NONE")
    val completed = SubjectAccessRequest(sarCaseReferenceNumber = "SAR-COMPLETE")
    completed.addServices(
      RequestServiceDetail(
        subjectAccessRequest = completed,
        serviceConfiguration = serviceConfigComplete,
        renderStatus = RenderStatus.COMPLETE,
      ),
    )
    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendReportsOverdueAlert(listOf(noServices, completed, timedOutSar), "3 HOURS")

    verify(slackClient, times(2)).chatPostMessage(messageCaptor.capture())
    assertThat(messageCaptor.allValues.map { it.channel }).containsExactlyInAnyOrder("test-channel-01", "team-channel-01")
    messageCaptor.allValues.forEach { message ->
      val fields = (message.blocks[1] as SectionBlock).fields.map { it.text }
      assertThat(fields).containsExactly(
        "*SAR*",
        "*Service*",
        "SAR-NONE",
        "No incomplete services",
        "SAR-COMPLETE",
        "No incomplete services",
        "SAR123",
        "Test (TestService)",
      )
      assertThat(fields).allMatch { it.isNotBlank() }
    }
  }

  @Test
  fun `should use a non-empty service field when timed out requests have no incomplete services`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)
    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()
    val request = SubjectAccessRequest(sarCaseReferenceNumber = "SAR-NONE")

    slackNotificationService.sendReportsTimedOutAlert(listOf(request))

    verify(slackClient).chatPostMessage(messageCaptor.capture())
    assertThat((messageCaptor.firstValue.blocks[1] as SectionBlock).fields.map { it.text })
      .containsExactly("*SAR*", "*Service*", "SAR-NONE", "No incomplete services")
  }

  @ParameterizedTest
  @ValueSource(ints = [0, 1, 4, 5, 8, 9])
  fun `should batch overdue reports within Slack field limits for every recipient`(count: Int) {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)

    val requests = (1..count).map { number ->
      val request = SubjectAccessRequest(sarCaseReferenceNumber = "SAR$number")
      request.addServices(
        RequestServiceDetail(
          subjectAccessRequest = request,
          serviceConfiguration = if (number % 2 == 0) serviceConfigComplete else serviceConfig,
          renderStatus = RenderStatus.PENDING,
        ),
      )
    }
    val expectedBatches = requests.chunked(4).ifEmpty { listOf(emptyList()) }
    val expectedChannels = buildList {
      add("test-channel-01")
      if (count >= 1) add("team-channel-01")
      if (count >= 2) add("team-channel-02")
    }
    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendReportsOverdueAlert(requests, "3 HOURS")

    verify(slackClient, times(expectedBatches.size * expectedChannels.size)).chatPostMessage(messageCaptor.capture())
    assertThat(messageCaptor.allValues.map { it.channel }.distinct()).containsExactlyElementsOf(expectedChannels)
    expectedChannels.forEach { channel ->
      val messages = messageCaptor.allValues.filter { it.channel == channel }
      assertThat(messages).hasSize(expectedBatches.size)
      messages.zip(expectedBatches).forEach { (message, batch) ->
        val section = message.blocks[1] as SectionBlock
        assertThat(section.text.text).contains("within 3 HOURS")
        assertThat(section.fields).hasSize(2 + 2 * batch.size)
        assertThat(section.fields.size).isLessThanOrEqualTo(10)
        assertThat(section.fields.map { it.text }).containsExactlyElementsOf(
          listOf("*SAR*", "*Service*") + batch.flatMap { request ->
            listOf(
              request.sarCaseReferenceNumber,
              request.services.single().serviceConfiguration.let { "${it.label} (${it.serviceName})" },
            )
          },
        )
      }
    }
  }

  @Test
  fun `should batch timed out reports within Slack field limits for every recipient`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>())).thenReturn(chatPostMessageResponse)

    val lastRequest = SubjectAccessRequest(sarCaseReferenceNumber = "SAR5")
    lastRequest.addServices(
      RequestServiceDetail(
        subjectAccessRequest = lastRequest,
        serviceConfiguration = serviceConfigComplete,
        renderStatus = RenderStatus.PENDING,
      ),
    )
    val requests = listOf(
      timedOutSar,
      SubjectAccessRequest(sarCaseReferenceNumber = "SAR2"),
      SubjectAccessRequest(sarCaseReferenceNumber = "SAR3"),
      SubjectAccessRequest(sarCaseReferenceNumber = "SAR4"),
      lastRequest,
    )
    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendReportsTimedOutAlert(requests)

    verify(slackClient, times(6)).chatPostMessage(messageCaptor.capture())
    listOf("test-channel-01", "team-channel-01", "team-channel-02").forEach { channel ->
      val sections = messageCaptor.allValues.filter { it.channel == channel }.map { it.blocks[1] as SectionBlock }
      assertThat(sections).hasSize(2)
      assertThat(sections.map { it.fields.size }).containsExactly(10, 4)
      assertThat(sections.flatMap { section -> section.fields.map { it.text } })
        .contains("SAR123", "SAR2", "SAR3", "SAR4", "SAR5")
    }
  }

  @Test
  fun `should send every timed out batch only to global recipients when team alerts are disabled`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>())).thenReturn(chatPostMessageResponse)
    val service = createSlackNotificationService(reportsTimedOutTeamNotificationsEnabled = false)
    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    service.sendReportsTimedOutAlert(List(5) { timedOutSar })

    verify(slackClient, times(2)).chatPostMessage(messageCaptor.capture())
    assertThat(messageCaptor.allValues.map { it.channel }).containsExactly("test-channel-01", "test-channel-01")
    assertThat(messageCaptor.allValues.map { (it.blocks[1] as SectionBlock).fields.size }).containsExactly(10, 4)
  }

  @Test
  fun `should only send timed out team slack alerts for non complete service details`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendReportsTimedOutAlert(listOf(timedOutSarWithCompletedService))

    verify(slackClient, times(2))
      .chatPostMessage(messageCaptor.capture())

    assertThat(messageCaptor.allValues.map { it.channel }).containsExactlyInAnyOrder(
      "test-channel-01",
      "team-channel-01",
    )
    assertThat(messageCaptor.allValues.map { it.channel }).doesNotContain("team-channel-02")

    val actual = messageCaptor.firstValue
    assertThat((actual.blocks[1] as SectionBlock).fields[2].text).isEqualTo("SAR456")
    assertThat((actual.blocks[1] as SectionBlock).fields[3].text).isEqualTo("Test (TestService)")
  }

  @Test
  fun `should send only global slack channels when template health team notifications are disabled`() {
    val service = createSlackNotificationService(templateHealthTeamNotificationsEnabled = false)

    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    service.sendTemplateHealthAlert(listOf(t1))

    verify(slackClient, times(1))
      .chatPostMessage(messageCaptor.capture())

    assertThat(messageCaptor.firstValue.channel).isEqualTo("test-channel-01")
  }

  @Test
  fun `should not send team slack channels when template health notifications are disabled and no global recipients exist`() {
    val service = createSlackNotificationService(
      templateErrorRecipients = emptyList(),
      templateHealthTeamNotificationsEnabled = false,
    )

    service.sendTemplateHealthAlert(listOf(t1))

    verify(slackClient, times(0))
      .chatPostMessage(any<ChatPostMessageRequest>())
  }

  @Test
  fun `should send only global slack channels when template registered team notifications are disabled`() {
    val service = createSlackNotificationService(templateRegisteredTeamNotificationsEnabled = false)

    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    service.sendNewTemplateVersionAlert(templateVersion)

    verify(slackClient, times(1))
      .chatPostMessage(messageCaptor.capture())

    assertThat(messageCaptor.firstValue.channel).isEqualTo("test-channel-01")
  }

  @Test
  fun `should send only global slack channels when timed out team notifications are disabled`() {
    val service = createSlackNotificationService(reportsTimedOutTeamNotificationsEnabled = false)

    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    service.sendReportsTimedOutAlert(listOf(timedOutSar))

    verify(slackClient, times(1))
      .chatPostMessage(messageCaptor.capture())

    assertThat(messageCaptor.firstValue.channel).isEqualTo("test-channel-01")
  }

  @Test
  fun `should send renderer service call failed alert to global and team slack channels`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)
    whenever(rendererServiceCallFailedAlertLimiter.shouldSend(any(), any()))
      .thenReturn(true)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    slackNotificationService.sendRendererServiceCallFailedAlert(
      subjectAccessRequest = timedOutSar,
      requestServiceDetail = timedOutSar.services.first(),
      failureType = RendererServiceFailureType.SAR_DATA,
      statusCode = 500,
      message = "renderer failed after retries",
    )

    verify(slackClient, times(2))
      .chatPostMessage(messageCaptor.capture())

    assertThat(messageCaptor.allValues.map { it.channel }).containsExactlyInAnyOrder(
      "test-channel-01",
      "team-channel-01",
    )

    val actual = messageCaptor.firstValue
    assertThat((actual.blocks[1] as SectionBlock).fields).hasSize(8)
    assertThat((actual.blocks[1] as SectionBlock).fields[0].text).isEqualTo("*SAR*")
    assertThat((actual.blocks[1] as SectionBlock).fields[1].text).isEqualTo("SAR123")
    assertThat((actual.blocks[1] as SectionBlock).fields[2].text).isEqualTo("*Service*")
    assertThat((actual.blocks[1] as SectionBlock).fields[3].text).isEqualTo("Test (TestService)")
    assertThat((actual.blocks[1] as SectionBlock).fields[4].text).isEqualTo("*Failure type*")
    assertThat((actual.blocks[1] as SectionBlock).fields[5].text).isEqualTo("SAR data")
    assertThat((actual.blocks[1] as SectionBlock).fields[6].text).isEqualTo("*Status code*")
    assertThat((actual.blocks[1] as SectionBlock).fields[7].text).isEqualTo("500")
  }

  @Test
  fun `should send only global slack channels when service call failed team notifications are disabled`() {
    val service = createSlackNotificationService(serviceCallFailedTeamNotificationsEnabled = false)

    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)
    whenever(rendererServiceCallFailedAlertLimiter.shouldSend(any(), any()))
      .thenReturn(true)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()

    service.sendRendererServiceCallFailedAlert(
      subjectAccessRequest = timedOutSar,
      requestServiceDetail = timedOutSar.services.first(),
      failureType = RendererServiceFailureType.SAR_DATA,
      statusCode = 500,
      message = "renderer failed after retries",
    )

    verify(slackClient, times(1))
      .chatPostMessage(messageCaptor.capture())

    assertThat(messageCaptor.firstValue.channel).isEqualTo("test-channel-01")
  }

  @Test
  fun `should suppress repeated renderer service call failed alerts within cooldown`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)
    whenever(rendererServiceCallFailedAlertLimiter.shouldSend(any(), any()))
      .thenReturn(true, false)

    slackNotificationService.sendRendererServiceCallFailedAlert(
      subjectAccessRequest = timedOutSar,
      requestServiceDetail = timedOutSar.services.first(),
      failureType = RendererServiceFailureType.SAR_DATA,
      statusCode = 500,
      message = "renderer failed after retries",
    )

    slackNotificationService.sendRendererServiceCallFailedAlert(
      subjectAccessRequest = timedOutSar,
      requestServiceDetail = timedOutSar.services.first(),
      failureType = RendererServiceFailureType.SAR_DATA,
      statusCode = 500,
      message = "renderer failed after retries",
    )

    verify(slackClient, times(2)).chatPostMessage(any<ChatPostMessageRequest>())
  }

  @Test
  fun `should not send renderer service call failed alert when limiter suppresses it`() {
    whenever(rendererServiceCallFailedAlertLimiter.shouldSend(any(), any()))
      .thenReturn(false)

    slackNotificationService.sendRendererServiceCallFailedAlert(
      subjectAccessRequest = timedOutSar,
      requestServiceDetail = timedOutSar.services.first(),
      failureType = RendererServiceFailureType.SAR_DATA,
      statusCode = 500,
      message = "renderer failed after retries",
    )

    verify(slackClient, times(0)).chatPostMessage(any<ChatPostMessageRequest>())
  }

  @Test
  fun `should not acquire renderer service call failed limiter when there are no recipients`() {
    val service = createSlackNotificationService(
      templateErrorRecipients = emptyList(),
      serviceCallFailedTeamNotificationsEnabled = false,
    )

    service.sendRendererServiceCallFailedAlert(
      subjectAccessRequest = timedOutSar,
      requestServiceDetail = timedOutSar.services.first(),
      failureType = RendererServiceFailureType.SAR_DATA,
      statusCode = 500,
      message = "renderer failed after retries",
    )

    verify(rendererServiceCallFailedAlertLimiter, times(0)).shouldSend(any(), any())
    verify(slackClient, times(0)).chatPostMessage(any<ChatPostMessageRequest>())
  }

  @ParameterizedTest
  @ValueSource(strings = ["health", "registered", "suspended", "unsuspended", "timed-out", "call-failed"])
  fun `should send each product alert to common and comma separated product channels with label and name`(alert: String) {
    serviceConfig.teamSlackChannelId = " team-channel-01 ,team-channel-03, team-channel-04, test-channel-01, team-channel-01,, ,"
    whenever(slackClient.chatPostMessage(any())).thenReturn(chatPostMessageResponse)
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(rendererServiceCallFailedAlertLimiter.shouldSend(any(), any())).thenReturn(true)

    when (alert) {
      "health" -> slackNotificationService.sendTemplateHealthAlert(listOf(t1, t2))
      "registered" -> slackNotificationService.sendNewTemplateVersionAlert(templateVersion)
      "suspended" -> slackNotificationService.sendSuspendProductAlert(serviceConfig)
      "unsuspended" -> slackNotificationService.sendUnsuspendProductAlert(serviceConfig)
      "timed-out" -> slackNotificationService.sendReportsTimedOutAlert(listOf(timedOutSarWithCompletedService))
      "call-failed" -> slackNotificationService.sendRendererServiceCallFailedAlert(
        timedOutSar,
        timedOutSar.services.first(),
        RendererServiceFailureType.SAR_DATA,
        500,
        "failed",
      )
      else -> error("Unknown alert: $alert")
    }

    val captor = argumentCaptor<ChatPostMessageRequest>()
    verify(slackClient, times(4)).chatPostMessage(captor.capture())
    assertThat(captor.allValues.map { it.channel }).containsExactlyInAnyOrder(
      "test-channel-01",
      "team-channel-01",
      "team-channel-03",
      "team-channel-04",
    )
    captor.allValues.forEach { request ->
      val sections = request.blocks.filterIsInstance<SectionBlock>()
      val text = sections.flatMap { section ->
        listOfNotNull(section.text?.text) + section.fields.orEmpty().map { it.text }
      }.joinToString("\n")
      assertThat(text).contains("Test (TestService)")
      assertThat(text).doesNotContain("CompleteService")
    }
  }

  @Test
  fun `should send only once to a channel shared by affected products`() {
    serviceConfig.teamSlackChannelId = "team-channel-01, shared-team-channel"
    serviceConfigWithoutTeamChannel.teamSlackChannelId = " shared-team-channel "
    whenever(slackClient.chatPostMessage(any())).thenReturn(chatPostMessageResponse)
    whenever(chatPostMessageResponse.isOk).thenReturn(true)

    slackNotificationService.sendTemplateHealthAlert(listOf(t1, t2))

    val captor = argumentCaptor<ChatPostMessageRequest>()
    verify(slackClient, times(3)).chatPostMessage(captor.capture())
    assertThat(captor.allValues.map { it.channel }).containsExactlyInAnyOrder(
      "test-channel-01",
      "team-channel-01",
      "shared-team-channel",
    )
  }

  @Test
  fun `should send alerts when only multiple product channels are configured`() {
    serviceConfig.teamSlackChannelId = "team-channel-03, team-channel-04"
    whenever(slackClient.chatPostMessage(any())).thenReturn(chatPostMessageResponse)
    whenever(chatPostMessageResponse.isOk).thenReturn(true)

    createSlackNotificationService(templateErrorRecipients = emptyList()).sendTemplateHealthAlert(listOf(t1))

    val captor = argumentCaptor<ChatPostMessageRequest>()
    verify(slackClient, times(2)).chatPostMessage(captor.capture())
    assertThat(captor.allValues.map { it.channel }).containsExactlyInAnyOrder("team-channel-03", "team-channel-04")
  }

  @Test
  fun `should exclude multiple product channels when team notifications are disabled`() {
    serviceConfig.teamSlackChannelId = "team-channel-03, team-channel-04"
    whenever(slackClient.chatPostMessage(any())).thenReturn(chatPostMessageResponse)
    whenever(chatPostMessageResponse.isOk).thenReturn(true)

    createSlackNotificationService(templateHealthTeamNotificationsEnabled = false).sendTemplateHealthAlert(listOf(t1))

    val captor = argumentCaptor<ChatPostMessageRequest>()
    verify(slackClient).chatPostMessage(captor.capture())
    assertThat(captor.firstValue.channel).isEqualTo("test-channel-01")
  }

  @Test
  fun `should render renderer service call failed message as capped plain text`() {
    whenever(chatPostMessageResponse.isOk).thenReturn(true)
    whenever(slackClient.chatPostMessage(any<ChatPostMessageRequest>()))
      .thenReturn(chatPostMessageResponse)
    whenever(rendererServiceCallFailedAlertLimiter.shouldSend(any(), any()))
      .thenReturn(true)

    val messageCaptor = argumentCaptor<ChatPostMessageRequest>()
    val upstreamMessage = "<!channel>" + "x".repeat(4000)

    slackNotificationService.sendRendererServiceCallFailedAlert(
      subjectAccessRequest = timedOutSar,
      requestServiceDetail = timedOutSar.services.first(),
      failureType = RendererServiceFailureType.SAR_DATA,
      statusCode = 500,
      message = upstreamMessage,
    )

    verify(slackClient, times(2)).chatPostMessage(messageCaptor.capture())

    val contextText = ((messageCaptor.firstValue.blocks[3] as ContextBlock).elements[0] as PlainTextObject).text

    assertThat(contextText).startsWith("<!channel>")
    assertThat(contextText).hasSize(3000)
    assertThat(contextText).endsWith("...")
    assertThat(((messageCaptor.firstValue.blocks[3] as ContextBlock).elements[1] as MarkdownTextObject).text)
      .isEqualTo("Environment: *test*")
  }
}
