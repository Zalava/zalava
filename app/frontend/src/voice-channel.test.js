import test from "node:test";
import assert from "node:assert/strict";
import {
  isVoiceBusyState,
  isVoiceInputReady,
  MICROPHONE_CONSTRAINTS,
  automaticPlaybackText,
  preferredRecorderMimeType,
  voiceErrorMessage,
  voiceStatusLabel,
  xsrfToken,
} from "./voice-channel.js";

test("xsrfToken extracts and decodes XSRF-TOKEN cookie", () => {
  assert.equal(xsrfToken("theme=dark; XSRF-TOKEN=abc%2F123%3D; other=1"), "abc/123=");
  assert.equal(xsrfToken("other=1"), "");
  assert.equal(xsrfToken(""), "");
});

test("preferredRecorderMimeType respects provider accepted types and browser support", () => {
  const mime = preferredRecorderMimeType(
    ["audio/ogg", "audio/wav"],
    (candidate) => candidate === "audio/ogg;codecs=opus",
  );
  assert.equal(mime, "audio/ogg;codecs=opus");

  const fallback = preferredRecorderMimeType(["audio/wav"], () => false);
  assert.equal(fallback, "");
});

test("voiceErrorMessage maps server codes into clear recovery messages", () => {
  assert.match(voiceErrorMessage(401, { code: "SESSION_REVOKED" }), /Sign in again/);
  assert.match(voiceErrorMessage(422, { code: "NO_SPEECH" }), /didn't catch any speech/);
  assert.match(voiceErrorMessage(413, { code: "LIMIT_EXCEEDED" }), /shorter message/);
  assert.match(voiceErrorMessage(503, { code: "RECOGNITION_UNAVAILABLE" }), /speech recognition/);
  assert.equal(
    voiceErrorMessage(502, { message: "Speech provider timed out" }),
    "Speech provider timed out",
  );
});

test("isVoiceInputReady requires recognition support and writable connected chat", () => {
  const base = {
    voiceStatus: { recognitionAvailable: true },
    providerConfigured: true,
    status: "Connected",
    conversationId: "conv-1",
    canSend: true,
    continuing: false,
    pending: false,
    conversationAction: "",
  };
  assert.equal(isVoiceInputReady(base), true);
  assert.equal(isVoiceInputReady({ ...base, voiceStatus: { recognitionAvailable: false } }), false);
  assert.equal(isVoiceInputReady({ ...base, canSend: false }), false);
  assert.equal(isVoiceInputReady({ ...base, pending: true }), false);
});

test("voiceStatusLabel maps active voice states", () => {
  assert.match(voiceStatusLabel("preparing"), /Starting microphone/);
  assert.match(voiceStatusLabel("listening"), /Listening/);
  assert.match(voiceStatusLabel("transcribing"), /Transcribing/);
  assert.match(voiceStatusLabel("thinking"), /Thinking/);
  assert.match(voiceStatusLabel("processing"), /Transcribing/);
  assert.match(voiceStatusLabel("speaking"), /Speaking/);
  assert.equal(voiceStatusLabel("idle"), "");
});

test("isVoiceBusyState treats preparing, listening, transcribing, thinking, and processing as busy", () => {
  assert.equal(isVoiceBusyState("preparing"), true);
  assert.equal(isVoiceBusyState("listening"), true);
  assert.equal(isVoiceBusyState("transcribing"), true);
  assert.equal(isVoiceBusyState("thinking"), true);
  assert.equal(isVoiceBusyState("processing"), true);
  assert.equal(isVoiceBusyState("speaking"), false);
  assert.equal(isVoiceBusyState("idle"), false);
});

test("automatic playback sends the same source as replay for a single formatting pass", () => {
  const replyText = "**1.** No tengo permiso para detener el módulo.";
  const spokenText = "1. No tengo permiso para detener el módulo.";
  assert.equal(automaticPlaybackText({ replyText, spokenText }), replyText);
  assert.equal(automaticPlaybackText({ replyText: "a".repeat(64_001), spokenText }), spokenText);
  assert.equal(automaticPlaybackText({ spokenText }), spokenText);
});

test("MICROPHONE_CONSTRAINTS enables browser echo cancellation, noise suppression, and AGC", () => {
  assert.deepEqual(MICROPHONE_CONSTRAINTS, {
    audio: {
      echoCancellation: true,
      noiseSuppression: true,
      autoGainControl: true,
    },
  });
});
