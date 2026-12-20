package org.zalava.assistant.voice.adapter.in.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.zalava.assistant.conversation.domain.ConversationReference;
import org.zalava.assistant.voice.application.port.in.VoiceChannelUseCases;
import org.zalava.assistant.voice.domain.VoiceChannelException;
import org.zalava.assistant.voice.domain.VoiceTranscriptResult;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.accounts.security.AuthenticatedActorResolver;

class VoiceChannelControllerTest {
  private VoiceChannelUseCases useCases;
  private AuthenticatedActorResolver actors;
  private VoiceChannelController controller;
  private Authentication authentication;
  private Actor actor;

  @BeforeEach
  void setUp() {
    useCases = mock(VoiceChannelUseCases.class);
    actors = mock(AuthenticatedActorResolver.class);
    controller = new VoiceChannelController(useCases, actors);
    authentication = new TestingAuthenticationToken("member", "pw", "ROLE_MEMBER");
    actor = new Actor(AccountId.newId());
    when(actors.actor(authentication)).thenReturn(actor);
  }

  @Test
  void cancelsWithOptionalBodyAndValidatesSpeakRequest() {
    var noBody = controller.cancel(null, authentication);
    assertThat(noBody.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    verify(useCases).cancel(actor, null);

    var withBody =
        controller.cancel(new VoiceChannelController.CancelRequest("turn-1"), authentication);
    assertThat(withBody.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    verify(useCases).cancel(actor, "turn-1");

    MockHttpServletRequest request = new MockHttpServletRequest();
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(() -> controller.speak(null, request, authentication))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.CONVERSATION_NOT_FOUND);

    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                controller.speak(
                    new VoiceChannelController.SpeakRequest("conv-1", "   ", null),
                    request,
                    authentication))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.INVALID_AUDIO);
  }

  @Test
  void mapsEveryVoiceChannelExceptionReasonToExpectedHttpStatus() {
    assertErrorStatus(VoiceChannelException.Reason.SESSION_REVOKED, HttpStatus.UNAUTHORIZED);
    assertErrorStatus(VoiceChannelException.Reason.CONVERSATION_NOT_FOUND, HttpStatus.NOT_FOUND);
    assertErrorStatus(VoiceChannelException.Reason.CONVERSATION_READ_ONLY, HttpStatus.CONFLICT);
    assertErrorStatus(VoiceChannelException.Reason.CANCELLED, HttpStatus.CONFLICT);
    assertErrorStatus(VoiceChannelException.Reason.INVALID_AUDIO, HttpStatus.BAD_REQUEST);
    assertErrorStatus(VoiceChannelException.Reason.UNSUPPORTED_FORMAT, HttpStatus.BAD_REQUEST);
    assertErrorStatus(VoiceChannelException.Reason.NO_SPEECH, HttpStatus.UNPROCESSABLE_ENTITY);
    assertErrorStatus(VoiceChannelException.Reason.LIMIT_EXCEEDED, HttpStatus.PAYLOAD_TOO_LARGE);
    assertErrorStatus(
        VoiceChannelException.Reason.RECOGNITION_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE);
    assertErrorStatus(
        VoiceChannelException.Reason.SYNTHESIS_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE);
    assertErrorStatus(
        VoiceChannelException.Reason.MODEL_NOT_CONFIGURED, HttpStatus.SERVICE_UNAVAILABLE);
    assertErrorStatus(VoiceChannelException.Reason.DEADLINE_EXCEEDED, HttpStatus.GATEWAY_TIMEOUT);
    assertErrorStatus(VoiceChannelException.Reason.PROVIDER_FAILED, HttpStatus.BAD_GATEWAY);
  }

  private void assertErrorStatus(VoiceChannelException.Reason reason, HttpStatus expectedStatus) {
    var response = controller.handleVoiceFailure(new VoiceChannelException(reason, "msg"));
    assertThat(response.getStatusCode()).isEqualTo(expectedStatus);
    assertThat(response.getBody().code()).isEqualTo(reason.name());
    assertThat(response.getBody().message()).isEqualTo("msg");
  }

  @Test
  void transcribesAudioWithNoStoreCacheControl() throws Exception {
    ConversationReference conversation = ConversationReference.newReference();
    when(useCases.maxRequestInputBytes()).thenReturn(1024L);
    when(useCases.transcribeAudio(
            eq(actor), eq(conversation), eq("audio/wav"), any(byte[].class), eq("turn-1"), any()))
        .thenReturn(new VoiceTranscriptResult(conversation.value(), "hola", true, "audio/wav"));
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setContentType("audio/wav");
    request.setContent(new byte[] {1, 2, 3});

    var response = controller.transcribe(conversation.value(), "turn-1", request, authentication);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getHeaders().getCacheControl()).contains("no-store");
    assertThat(response.getBody().transcript()).isEqualTo("hola");
    assertThat(response.getBody().synthesisAvailable()).isTrue();
  }
}
