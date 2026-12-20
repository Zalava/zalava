export function xsrfToken(cookieString = typeof document !== "undefined" ? document.cookie : "") {
  if (!cookieString) return "";
  const entry = cookieString
    .split("; ")
    .find((value) => value.startsWith("XSRF-TOKEN="));
  return entry ? decodeURIComponent(entry.slice("XSRF-TOKEN=".length)) : "";
}

export function preferredRecorderMimeType(
  acceptedTypes = [],
  isTypeSupported =
    typeof MediaRecorder !== "undefined" && typeof MediaRecorder.isTypeSupported === "function"
      ? (type) => MediaRecorder.isTypeSupported(type)
      : () => false,
) {
  const candidates = [];
  const accepted = new Set(acceptedTypes);
  if (accepted.size === 0 || accepted.has("audio/webm")) {
    candidates.push("audio/webm;codecs=opus", "audio/webm");
  }
  if (accepted.size === 0 || accepted.has("audio/ogg")) {
    candidates.push("audio/ogg;codecs=opus", "audio/ogg");
  }
  if (accepted.has("audio/wav")) {
    candidates.push("audio/wav");
  }
  if (accepted.has("audio/mpeg")) {
    candidates.push("audio/mpeg");
  }
  return candidates.find((candidate) => isTypeSupported(candidate)) ?? "";
}

export function voiceErrorMessage(status, payload) {
  const code = payload?.code;
  if (code === "SESSION_REVOKED" || status === 401) {
    return "Your session expired or was revoked. Sign in again to use voice.";
  }
  if (code === "CONVERSATION_NOT_FOUND" || status === 404) {
    return "This conversation is no longer available.";
  }
  if (code === "CONVERSATION_READ_ONLY") {
    return "This conversation is read-only. Continue in a web chat before speaking.";
  }
  if (code === "LIMIT_EXCEEDED" || status === 413) {
    return "Your voice recording exceeded the size limit. Try a shorter message.";
  }
  if (code === "MODEL_NOT_CONFIGURED") {
    return "Configure a model provider before using voice.";
  }
  if (code === "RECOGNITION_UNAVAILABLE") {
    return "Voice input is unavailable because no speech recognition module is active.";
  }
  if (code === "SYNTHESIS_UNAVAILABLE") {
    return "Spoken playback is unavailable because no speech synthesis module is active.";
  }
  if (code === "UNSUPPORTED_FORMAT") {
    return "This browser audio format is not supported by the active speech module.";
  }
  if (code === "NO_SPEECH" || status === 422) {
    return "I didn't catch any speech. Press Speak and try again.";
  }
  if (code === "INVALID_AUDIO") {
    return "No audio was captured. Press Speak and try again.";
  }
  if (code === "DEADLINE_EXCEEDED" || status === 504) {
    return "Speech processing timed out. Try a shorter message.";
  }
  if (code === "CANCELLED") {
    return "Voice request cancelled.";
  }
  if (payload?.message) {
    return payload.message;
  }
  return "Zalava could not complete that voice request.";
}

export function isVoiceInputReady({
  voiceStatus,
  providerConfigured,
  status,
  conversationId,
  canSend,
  continuing,
  pending,
  conversationAction,
  voiceBusy = false,
}) {
  return Boolean(
    voiceStatus?.recognitionAvailable &&
      providerConfigured &&
      status === "Connected" &&
      conversationId &&
      canSend &&
      !continuing &&
      !pending &&
      !conversationAction &&
      !voiceBusy,
  );
}

export function isVoiceBusyState(voiceState) {
  return (
    voiceState === "preparing" ||
    voiceState === "listening" ||
    voiceState === "transcribing" ||
    voiceState === "thinking" ||
    voiceState === "processing"
  );
}

export function voiceStatusLabel(voiceState) {
  switch (voiceState) {
    case "preparing":
      return "Starting microphone…";
    case "listening":
      return "Listening… Press Stop when you finish speaking.";
    case "transcribing":
      return "Transcribing…";
    case "thinking":
      return "Thinking…";
    case "processing":
      return "Transcribing and thinking…";
    case "speaking":
      return "Speaking reply…";
    default:
      return "";
  }
}

/** Opens a progressive media source when the browser can append the server's audio format. */
export function openStreamingAudio(response, signal) {
  const contentType = response.headers.get("content-type");
  if (!contentType || !response.body || !globalThis.MediaSource?.isTypeSupported(contentType)) {
    return null;
  }
  const source = new MediaSource();
  const url = URL.createObjectURL(source);
  const audio = new Audio();
  const finished = appendAudio();
  audio.src = url;
  return { audio, url, finished };

  async function appendAudio() {
    await waitForMediaEvent(source, "sourceopen", signal);
    const buffer = source.addSourceBuffer(contentType);
    const reader = response.body.getReader();
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        await waitForMediaEvent(buffer, "updateend", signal, () => buffer.appendBuffer(value));
      }
      signal.throwIfAborted();
      source.endOfStream();
    } finally {
      reader.releaseLock();
    }
  }
}

function waitForMediaEvent(target, event, signal, start) {
  return new Promise((resolve, reject) => {
    const finish = (callback, error) => {
      target.removeEventListener(event, complete);
      target.removeEventListener("error", failed);
      signal.removeEventListener("abort", aborted);
      callback(error);
    };
    const complete = () => finish(resolve);
    const failed = () => finish(reject, new Error("Audio decoding failed."));
    const aborted = () => finish(reject, signal.reason);
    if (signal.aborted) {
      aborted();
      return;
    }
    target.addEventListener(event, complete);
    target.addEventListener("error", failed);
    signal.addEventListener("abort", aborted);
    try {
      start?.();
    } catch (error) {
      finish(reject, error);
    }
  });
}

export const MICROPHONE_CONSTRAINTS = {
  audio: {
    echoCancellation: true,
    noiseSuppression: true,
    autoGainControl: true,
  },
};

// /speak formats the source just as it does for manual playback. Only use
// the preformatted preview when the full reply exceeds the HTTP input limit.
export function automaticPlaybackText({ replyText, spokenText }) {
  return replyText?.trim() && replyText.length <= 64_000 ? replyText : spokenText;
}
