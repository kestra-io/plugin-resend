package io.kestra.plugin.resend.email;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.resend.Resend;
import com.resend.core.exception.ResendException;
import com.resend.services.emails.Emails;
import com.resend.services.emails.model.Email;

import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.core.utils.IdUtils;

import jakarta.inject.Inject;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

@KestraTest
class GetTest {
    private static final String API_KEY = "re_secret_key";
    private static final String EMAIL_ID = "49a3999c-0ce1-4ea6-ab68-afcd6dc2e794";

    @Inject
    private RunContextFactory runContextFactory;

    private Get task(String emailId) {
        return Get.builder()
            .id(IdUtils.create())
            .type(Get.class.getName())
            .apiKey(Property.ofValue(API_KEY))
            .emailId(Property.ofValue(emailId))
            .build();
    }

    @Test
    void getMapsEmailToOutput() throws Exception {
        var email = new Email();
        email.setId(EMAIL_ID);
        email.setFrom("alerts@example.com");
        email.setTo(List.of("user@example.com"));
        email.setCc(List.of("cc@example.com"));
        email.setBcc(List.of("bcc@example.com"));
        email.setReplyTo(List.of("reply@example.com"));
        email.setSubject("Invoice #1042");
        email.setHtml("<p>Hello</p>");
        email.setText("Hello");
        email.setCreatedAt("2026-12-20T10:00:00.000Z");
        email.setLastEvent("delivered");
        email.setMessageId("<msg-id@resend.com>");

        var mockEmails = mock(Emails.class);
        when(mockEmails.get(EMAIL_ID)).thenReturn(email);

        try (var ignored = mockConstruction(Resend.class, (mock, context) -> when(mock.emails()).thenReturn(mockEmails))) {
            var output = task(EMAIL_ID).run(runContextFactory.of());

            assertThat(output.getId(), is(EMAIL_ID));
            assertThat(output.getFrom(), is("alerts@example.com"));
            assertThat(output.getTo(), contains("user@example.com"));
            assertThat(output.getCc(), contains("cc@example.com"));
            assertThat(output.getBcc(), contains("bcc@example.com"));
            assertThat(output.getReplyTo(), contains("reply@example.com"));
            assertThat(output.getSubject(), is("Invoice #1042"));
            assertThat(output.getHtml(), is("<p>Hello</p>"));
            assertThat(output.getText(), is("Hello"));
            assertThat(output.getCreatedAt(), is(Instant.parse("2026-12-20T10:00:00.000Z")));
            assertThat(output.getLastEvent(), is("delivered"));
            assertThat(output.getMessageId(), is("<msg-id@resend.com>"));
        }
    }

    @Test
    void getFailsOnEmptyResponse() throws Exception {
        var mockEmails = mock(Emails.class);
        when(mockEmails.get(EMAIL_ID)).thenReturn(new Email());

        try (var ignored = mockConstruction(Resend.class, (mock, context) -> when(mock.emails()).thenReturn(mockEmails))) {
            var e = assertThrows(IllegalStateException.class, () -> task(EMAIL_ID).run(runContextFactory.of()));

            assertThat(e.getMessage(), containsString(EMAIL_ID));
            assertThat(e.getMessage(), not(containsString(API_KEY)));
        }
    }

    @Test
    void getWrapsResendExceptionWithoutLeakingApiKey() throws Exception {
        var mockEmails = mock(Emails.class);
        when(mockEmails.get(EMAIL_ID)).thenThrow(new ResendException("Email not found"));

        try (var ignored = mockConstruction(Resend.class, (mock, context) -> when(mock.emails()).thenReturn(mockEmails))) {
            var e = assertThrows(IllegalStateException.class, () -> task(EMAIL_ID).run(runContextFactory.of()));

            assertThat(e.getMessage(), containsString(EMAIL_ID));
            assertThat(e.getMessage(), containsString("Email not found"));
            assertThat(e.getMessage(), not(containsString(API_KEY)));
        }
    }

    @Test
    void getFailsOnBlankEmailId() {
        var e = assertThrows(IllegalArgumentException.class, () -> task(" ").run(runContextFactory.of()));

        assertThat(e.getMessage(), containsString("emailId"));
    }

    @Test
    void getRendersTemplatedEmailId() throws Exception {
        var email = new Email();
        email.setId(EMAIL_ID);
        email.setLastEvent("scheduled");

        var mockEmails = mock(Emails.class);
        when(mockEmails.get(EMAIL_ID)).thenReturn(email);

        var task = Get.builder()
            .id(IdUtils.create())
            .type(Get.class.getName())
            .apiKey(Property.ofValue(API_KEY))
            .emailId(Property.ofExpression("{{ emailId }}"))
            .build();

        try (var ignored = mockConstruction(Resend.class, (mock, context) -> when(mock.emails()).thenReturn(mockEmails))) {
            var output = task.run(runContextFactory.of(Map.of("emailId", EMAIL_ID)));

            assertThat(output.getId(), is(EMAIL_ID));
            assertThat(output.getLastEvent(), is("scheduled"));
            assertThat(output.getHtml(), nullValue());
        }
    }

    @Test
    void getFailsOnMissingApiKey() {
        var task = Get.builder()
            .id(IdUtils.create())
            .type(Get.class.getName())
            .emailId(Property.ofValue(EMAIL_ID))
            .build();

        var e = assertThrows(IllegalArgumentException.class, () -> task.run(runContextFactory.of()));

        assertThat(e.getMessage(), containsString("apiKey"));
    }

    @Test
    void getRejectsEmailIdWithPathTraversal() {
        var e = assertThrows(IllegalArgumentException.class, () -> task("../domains").run(runContextFactory.of()));

        assertThat(e.getMessage(), containsString("emailId"));
    }

    @Test
    void getParsesShortOffsetCreatedAt() throws Exception {
        var email = new Email();
        email.setId(EMAIL_ID);
        email.setCreatedAt("2026-12-20 10:00:00.000+00");

        var mockEmails = mock(Emails.class);
        when(mockEmails.get(EMAIL_ID)).thenReturn(email);

        try (var ignored = mockConstruction(Resend.class, (mock, context) -> when(mock.emails()).thenReturn(mockEmails))) {
            var output = task(EMAIL_ID).run(runContextFactory.of());

            assertThat(output.getCreatedAt(), is(Instant.parse("2026-12-20T10:00:00.000Z")));
        }
    }

    @Test
    void getFailsOnInvalidCreatedAt() throws Exception {
        var email = new Email();
        email.setId(EMAIL_ID);
        email.setCreatedAt("not-a-timestamp");

        var mockEmails = mock(Emails.class);
        when(mockEmails.get(EMAIL_ID)).thenReturn(email);

        try (var ignored = mockConstruction(Resend.class, (mock, context) -> when(mock.emails()).thenReturn(mockEmails))) {
            var e = assertThrows(IllegalStateException.class, () -> task(EMAIL_ID).run(runContextFactory.of()));

            assertThat(e.getMessage(), containsString("createdAt"));
        }
    }
}