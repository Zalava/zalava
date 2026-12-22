import {
  AssistantRuntimeProvider,
  ThreadPrimitive,
  MessagePrimitive,
  useAuiState,
  useMessageTiming,
  AttachmentPrimitive,
  ComposerPrimitive,
  useAui,
  useAuiEvent,
  useExternalStoreRuntime,
} from "@assistant-ui/react";
import { createContext, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import Markdown from "react-markdown";
import remarkGfm from "remark-gfm";
import { hasActionUpdate, providerReturnedSuccess } from "./action-outcomes.js";
import { partitionApprovals } from "./approval-cards.js";
import { readSidebarPreference, writeSidebarPreference } from "./conversation-sidebar.js";
import { ConversationSidebar } from "./ConversationSidebar.jsx";
import { InlineApprovalCard } from "./InlineApprovalCard.jsx";
import { loadInspectorPreference, saveInspectorPreference } from "./message-inspector.js";
import { MessageInspector } from "./MessageInspector.jsx";
import { extractTrustedSurfaceRef } from "./surfaces/a2ui-catalog.js";
import { registerHtmxSurfaceLifecycle } from "./surfaces/surface-mount.jsx";
import { ZalavaA2uiSurface } from "./surfaces/ZalavaA2uiSurface.jsx";
import { ChatAppSurfaces } from "./surfaces/ChatAppSurfaces.jsx";
import {
  isVoiceBusyState,
  isVoiceInputReady,
  MICROPHONE_CONSTRAINTS,
  automaticPlaybackText,
  openStreamingAudio,
  preferredRecorderMimeType,
  voiceErrorMessage,
  voiceStatusLabel,
  xsrfToken,
} from "./voice-channel.js";
import "./style.css";

const rootEl = document.getElementById("root");
const providerConfigured = rootEl?.dataset.providerConfigured === "true";
const providerSetupAllowed = rootEl?.dataset.providerSetupAllowed === "true";

const ZalavaChatContext = createContext(null);
const SELECTED_CONVERSATION_KEY = "zalava.chat.selectedConversation";
function rememberedConversation() { try { return sessionStorage.getItem(SELECTED_CONVERSATION_KEY); } catch { return null; } }
function rememberConversation(id) { try { sessionStorage.setItem(SELECTED_CONVERSATION_KEY, id); } catch { /* Storage is optional; ownership is checked by Zalava. */ } }
function conversationDate(value) {
  if (!value) return "Date unavailable";
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "Date unavailable" : new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" }).format(date);
}
const MAX_ATTACHMENT_BYTES = 5 * 1024 * 1024;
const ACCEPT =
  ".txt,.text,.md,.markdown,.html,.htm,.pdf,.docx," +
  "text/plain,text/markdown,text/html,application/pdf," +
  "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

const CONTENT_TYPES = {
  txt: "text/plain",
  text: "text/plain",
  md: "text/markdown",
  markdown: "text/markdown",
  html: "text/html",
  htm: "text/html",
  pdf: "application/pdf",
  docx: "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
};

function messageText(message) {
  return message.content?.find((part) => part.type === "text")?.text ?? "";
}

function contentTypeFor(file) {
  if (file.type && Object.values(CONTENT_TYPES).includes(file.type)) return file.type;
  const extension = file.name?.split(".").pop()?.toLowerCase();
  return CONTENT_TYPES[extension] ?? null;
}

function toBase64(buffer) {
  const bytes = new Uint8Array(buffer);
  let binary = "";
  const chunk = 0x8000;
  for (let index = 0; index < bytes.length; index += chunk) {
    binary += String.fromCharCode.apply(null, bytes.subarray(index, index + chunk));
  }
  return btoa(binary);
}

function attachmentErrorText(payload) {
  const event = payload?.payload ?? payload;
  if (event?.reason === "not-accepted") {
    return `Unsupported attachment type: ${event.contentType || "unknown"}`;
  }
  return event?.message ?? "Zalava could not add that attachment";
}

function AttachmentErrorReporter({ onError }) {
  useAuiEvent({ scope: "*", event: "composer.attachmentAddError" }, (payload) => {
    onError(attachmentErrorText(payload));
  });
  return null;
}

function ZalavaRuntime({ children }) {
  const [messages, setMessages] = useState([]);
  const [memoryReviews, setMemoryReviews] = useState([]);
  const [memoryDecision, setMemoryDecision] = useState(null);
  const [memoryFeedback, setMemoryFeedback] = useState("");
  const [documentProcessing, setDocumentProcessing] = useState(null);
  const [conversationId, setConversationId] = useState(null);
  const [conversationIds, setConversationIds] = useState([]);
  const [conversationSummaries, setConversationSummaries] = useState([]);
  const ownedConversationIds = useRef([]);
  const [jobs, setJobs] = useState({});
  const [approvals, setApprovals] = useState({});
  const [permissionFeedback, setPermissionFeedback] = useState("");
  const [imports, setImports] = useState([]);
  const [uploadedFiles, setUploadedFiles] = useState([]);
  const [pendingImports, setPendingImports] = useState([]);
  const [uploadError, setUploadError] = useState(null);
  const [status, setStatus] = useState("Connecting");
  const [connectionAttempt, setConnectionAttempt] = useState(0);
  const [conversationAction, setConversationAction] = useState("");
  const [conversationNotice, setConversationNotice] = useState("");
  const conversationActionRef = useRef("");
  const [origin, setOrigin] = useState("web");
  const [canSend, setCanSend] = useState(false);
  const [canContinue, setCanContinue] = useState(false);
  const [continuing, setContinuing] = useState(false);
  const [commandError, setCommandError] = useState(null);
  const [voiceStatus, setVoiceStatus] = useState(null);
  const [voiceState, setVoiceState] = useState("idle");
  const [voiceMuted, setVoiceMuted] = useState(false);
  const [voiceError, setVoiceError] = useState(null);
  const [pendingSpeakReply, setPendingSpeakReply] = useState(null);
  const [pendingVoiceTurn, setPendingVoiceTurn] = useState(null);
  const [speakingMessageId, setSpeakingMessageId] = useState(null);
  const selectedConversation = useRef(null);
  const conversationIdRef = useRef(null);
  const voiceMutedRef = useRef(false);
  const voicePreparingRef = useRef(false);
  const voiceBarRef = useRef(null);
  const pttButtonRef = useRef(null);
  const socket = useRef(null);
  const pendingAttachments = useRef(new Map());
  const sendCommandRef = useRef(() => false);
  const mediaRecorderRef = useRef(null);
  const voiceAbortRef = useRef(null);
  const playbackRequestRef = useRef(null);
  const activeVoiceTurnIdRef = useRef(null);
  const pendingVoiceChatRef = useRef(null);
  const synthesizeAndPlayRef = useRef(null);
  const voiceCancelledRef = useRef(false);
  const audioPlaybackRef = useRef(null);

  useEffect(() => {
    let active = true;
    const finishAction = (event) => {
      const action = conversationActionRef.current;
      if (!action || (action === "rename" ? event !== "list" : event !== "snapshot")) return;
      conversationActionRef.current = "";
      setConversationAction("");
      setConversationNotice(action === "rename" ? "Conversation name saved." : action === "create" ? "Conversation created." : "Conversation loaded.");
    };
    const protocol = window.location.protocol === "https:" ? "wss" : "ws";
    const connection = new WebSocket(`${protocol}://${window.location.host}/ws/ui/chat`);
    socket.current = connection;
    connection.onopen = () => { if (active) setStatus("Connected"); };
    connection.onclose = () => {
      if (!active) return;
      setStatus("Disconnected");
      setConversationAction(""); conversationActionRef.current = "";
      setContinuing(false);
      setPendingImports([]);
      if (pendingVoiceChatRef.current) {
        pendingVoiceChatRef.current = null;
        setVoiceError("The connection was interrupted. Reconnect to check the conversation before trying again.");
        setVoiceState("idle");
      }
      pendingAttachments.current.forEach(pending => pending.reject(new Error("The connection was interrupted. Reconnect and try again.")));
      pendingAttachments.current.clear();
      setMessages(current => current.map(message => message.streaming ? { ...message, streaming: false, failure: true, content: message.content || "The connection was interrupted. Reconnect before trying again." } : message));
    };
    connection.onerror = () => { if (active) setStatus("Connection error"); };
    connection.onmessage = ({ data }) => {
      if (!active) return;
      const event = JSON.parse(data);
      if (event.type === "conversation.list") {
        setConversationIds(event.conversationIds);
        ownedConversationIds.current = event.conversationIds;
        setConversationSummaries(event.conversations ?? []);
        finishAction("list");
      } else if (event.type === "conversation.snapshot") {
        const remembered = rememberedConversation();
        if (!selectedConversation.current && remembered && remembered !== event.conversationId && ownedConversationIds.current.includes(remembered)) {
          selectedConversation.current = remembered;
          connection.send(JSON.stringify({ protocol: "zalava.ui/v1", type: "chat.select", conversationId: remembered }));
          return;
        }
        selectedConversation.current = event.conversationId;
        rememberConversation(event.conversationId);
        setConversationId(event.conversationId);
        finishAction("snapshot");
        setOrigin(event.channelId ?? "web");
        setCanSend(event.canSend === true);
        setCanContinue(event.canContinue === true);
        setContinuing(false);
        setCommandError(null);
        setPermissionFeedback("");
        setMessages(event.messages.map((message) => ({ role: message.role, content: message.text, attachmentNames: message.attachmentNames ?? [], runId: message.runId })));
      } else if (event.type === "document.processing") {
        setDocumentProcessing(event.available);
      } else if (event.type === "memory.reviews") {
        setMemoryReviews(event.reviews);
      } else if (event.type === "chat.delta") {
        if (event.conversationId !== selectedConversation.current) return;
        setMessages((current) => {
          const last = current.at(-1);
          if (last?.role === "assistant" && last.streaming) {
            return [...current.slice(0, -1), { ...last, content: last.content + event.text }];
          }
          return [...current, { role: "assistant", content: event.text, streaming: true }];
        });
      } else if (event.type === "chat.completed") {
        if (event.conversationId !== selectedConversation.current) return;
        setMessages((current) => [
          ...current.filter((message) => !message.streaming),
          { role: "assistant", content: event.text, jobIds: event.jobIds, runId: event.runId },
        ]);
        const activeVoice = pendingVoiceChatRef.current;
        if (activeVoice && activeVoice.conversationId === event.conversationId) {
          pendingVoiceChatRef.current = null;
          activeVoiceTurnIdRef.current = null;
          setEvidenceAttempt((v) => v + 1);
          if (activeVoice.synthesisAvailable && !voiceMutedRef.current && event.text?.trim()) {
            void synthesizeAndPlayRef.current?.(
              automaticPlaybackText({ replyText: event.text }),
              event.conversationId,
              activeVoice.turnId,
              event.runId ?? null,
            );
          } else {
            restoreVoiceFocus();
            setVoiceState("idle");
          }
        }
      } else if (event.type === "job.updated") {
        setApprovals((current) => Object.fromEntries(Object.entries(current).map(([id, entry]) =>
          [id, entry.jobId === event.jobId && entry.submitting ? { ...entry, status: entry.pendingDecision === "deny" ? "denied" : "completed", pending: false, submitting: false, pendingDecision: undefined } : entry])));
        setJobs((current) => ({ ...current, [event.jobId]: { status: event.status, summary: event.summary } }));
      } else if (event.type === "permission.requested") {
        setApprovals((current) => ({
          ...current,
          [event.requestId]: {
            jobId: event.jobId,
            summary: event.summary,
            status: "pending",
            pending: true,
          },
        }));
      } else if (event.type === "permission.direct") {
        setApprovals((current) => ({
          ...Object.fromEntries(Object.entries(current).filter(([, entry]) => !entry.direct)),
          ...Object.fromEntries(
            event.requests.map((request) => {
              const status = request.status ?? "pending";
              const stillPending = status === "pending";
              const existing = current[request.requestId];
              const wasSubmitting = stillPending && Boolean(existing?.submitting);
              return [
                request.requestId,
                {
                  ...request,
                  status,
                  direct: true,
                  pending: stillPending,
                  submitting: wasSubmitting,
                  pendingDecision: wasSubmitting ? existing?.pendingDecision : undefined,
                },
              ];
            }),
          ),
        }));
        setPermissionFeedback(event.feedback ?? "");
        if (event.feedback) setEvidenceAttempt(value => value + 1);
      } else if (event.type === "attachment.available") {
        if (event.attachmentId) {
          setUploadedFiles((current) => [...current.filter((entry) => entry.attachmentId !== event.attachmentId), event]);
          setPendingImports((current) => current.filter((id) => id !== event.attachmentId));
        }
        setUploadError(null);
        if (event.intent === "knowledge-import") {
          setImports((current) =>
            current.some((entry) => entry.sourceId === event.sourceId) ? current : [...current, event],
          );
        } else {
          const pending = pendingAttachments.current.get(event.name);
          if (pending) {
            pendingAttachments.current.delete(event.name);
            pending.resolve({
              id: event.attachmentId,
              type: "document",
              name: event.name,
              contentType: event.contentType,
              file: pending.file,
              status: { type: "requires-action", reason: "composer-send" },
              content: [],
            });
          }
        }
      } else if (event.type === "attachment.removed") {
        setUploadedFiles((current) => current.filter((entry) => entry.attachmentId !== event.attachmentId));
      } else if (event.type === "failure") {
        setPendingImports([]);
        setConversationAction(""); conversationActionRef.current = "";
        setContinuing(false);
        if (event.operation !== "chat.send") setCommandError(event.message);
        setApprovals((current) => Object.fromEntries(Object.entries(current).map(([id, entry]) =>
          [id, { ...entry, submitting: false }])));
        pendingAttachments.current.forEach((pending) => pending.reject(new Error(event.message)));
        pendingAttachments.current.clear();
        if (event.operation === "chat.send") setMessages((current) => [
          ...current.filter((message) => !message.streaming),
          { role: "assistant", content: event.message, failure: true, runId:event.runId },
        ]);
        if (
          pendingVoiceChatRef.current &&
          (event.operation === "chat.send" || event.operation === "command")
        ) {
          pendingVoiceChatRef.current = null;
          activeVoiceTurnIdRef.current = null;
          setVoiceError(event.message || "Zalava could not complete that voice request.");
          setVoiceState("idle");
        }
      }
    };
    return () => { active = false; connection.close(); };
  }, [connectionAttempt]);

  useEffect(() => {
    voiceMutedRef.current = voiceMuted;
  }, [voiceMuted]);

  useEffect(() => {
    let active = true;
    fetch("/chat/voice/status")
      .then((response) =>
        response.ok
          ? response.json()
          : {
              recognitionAvailable: false,
              synthesisAvailable: false,
              streamingSynthesis: false,
              maxInputBytes: 0,
              acceptedInputMediaTypes: [],
              outputMediaType: null,
            },
      )
      .then((data) => {
        if (active && data) setVoiceStatus(data);
      })
      .catch(() => {
        if (active) {
          setVoiceStatus({
            recognitionAvailable: false,
            synthesisAvailable: false,
            streamingSynthesis: false,
            maxInputBytes: 0,
            acceptedInputMediaTypes: [],
            outputMediaType: null,
          });
        }
      });
    return () => {
      active = false;
    };
  }, [connectionAttempt]);

  const restoreVoiceFocus = () => {
    if (voiceBarRef.current?.contains(document.activeElement)) {
      requestAnimationFrame(() => pttButtonRef.current?.focus());
    }
  };

  const requestVoiceCancellation = (turnId) => {
    if (!turnId) return;
    const token = xsrfToken();
    fetch("/chat/voice/cancel", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        ...(token ? { "X-XSRF-TOKEN": token } : {}),
      },
      body: JSON.stringify({ turnId }),
    }).catch(() => {});
  };

  const stopAudioPlayback = (resetState = true, cancelProvider = true) => {
    const request = playbackRequestRef.current;
    playbackRequestRef.current = null;
    if (request) {
      request.controller.abort();
      if (cancelProvider) requestVoiceCancellation(request.turnId);
    }
    const active = audioPlaybackRef.current;
    if (active) {
      audioPlaybackRef.current = null;
      active.audio.onended = null;
      active.audio.onerror = null;
      active.audio.pause();
      active.audio.removeAttribute("src");
      active.audio.load();
      URL.revokeObjectURL(active.url);
    }
    if (resetState) {
      restoreVoiceFocus();
      setSpeakingMessageId(null);
      setVoiceState((current) => (current === "speaking" ? "idle" : current));
    }
  };

  useLayoutEffect(() => {
    conversationIdRef.current = conversationId;
    voiceCancelledRef.current = true;
    voicePreparingRef.current = false;
    if (mediaRecorderRef.current?.recorder?.state === "recording") {
      try {
        mediaRecorderRef.current.recorder.stop();
      } catch {
        /* ignore */
      }
    }
    mediaRecorderRef.current?.stream?.getTracks?.().forEach((track) => track.stop());
    mediaRecorderRef.current = null;
    voiceAbortRef.current?.abort();
    const pendingVoice = pendingVoiceChatRef.current;
    pendingVoiceChatRef.current = null;
    if (pendingVoice?.turnId) requestVoiceCancellation(pendingVoice.turnId);
    stopAudioPlayback(true, true);
    setVoiceError(null);
    setPendingSpeakReply(null);
    setPendingVoiceTurn(null);
    setVoiceState("idle");
  }, [conversationId]);

  useEffect(() => {
    return () => {
      voiceCancelledRef.current = true;
      voiceAbortRef.current?.abort();
      const pendingVoice = pendingVoiceChatRef.current;
      pendingVoiceChatRef.current = null;
      if (pendingVoice?.turnId) requestVoiceCancellation(pendingVoice.turnId);
      if (mediaRecorderRef.current?.recorder?.state === "recording") {
        try {
          mediaRecorderRef.current.recorder.stop();
        } catch {
          /* ignore */
        }
      }
      mediaRecorderRef.current?.stream?.getTracks?.().forEach((track) => track.stop());
      stopAudioPlayback(false);
    };
  }, []);

  useEffect(() => {
    if (!conversationAction) return;
    const timeout = setTimeout(() => {
      conversationActionRef.current = "";
      setConversationAction("");
      setCommandError("Zalava did not confirm the conversation change. Reconnect to check its result before trying again.");
    }, 15000);
    return () => clearTimeout(timeout);
  }, [conversationAction]);

  const sendCommand = (command) => {
    if (socket.current?.readyState === WebSocket.OPEN) {
      socket.current.send(JSON.stringify({ protocol: "zalava.ui/v1", ...command }));
      return true;
    }
    return false;
  };
  sendCommandRef.current = sendCommand;

  const changeConversation = (action, command, label) => {
    if (conversationActionRef.current) return;
    setCommandError(null); setConversationNotice("");
    conversationActionRef.current = action;
    setConversationAction(label);
    if (!sendCommand(command)) {
      conversationActionRef.current = ""; setConversationAction("");
      setCommandError("Zalava is disconnected. Reconnect before changing the conversation.");
    }
  };

  const attachmentAdapter = useMemo(
    () => ({
      accept: ACCEPT,
      add: async ({ file }) => {
        if (!providerConfigured) throw new Error("Configure a provider before attaching files to Chat.");
        setUploadError(null);
        const contentType = contentTypeFor(file);
        if (!contentType) throw new Error(`Unsupported attachment type: ${file.name}`);
        if (file.size > MAX_ATTACHMENT_BYTES) {
          throw new Error(`${file.name} exceeds the 5 MiB attachment limit`);
        }
        const content = toBase64(await file.arrayBuffer());
        return await new Promise((resolve, reject) => {
          pendingAttachments.current.set(file.name, { resolve, reject, file });
          if (
            !sendCommandRef.current({
              type: "attachment.put",
              intent: "task-only",
              name: file.name,
              contentType,
              content,
            })
          ) {
            pendingAttachments.current.delete(file.name);
        reject(new Error("Zalava is not connected"));
          }
        });
      },
      send: async (attachment) => ({
        id: attachment.id,
        type: attachment.type,
        name: attachment.name,
        contentType: attachment.contentType,
        file: attachment.file,
        status: { type: "complete" },
        content: [
          {
            type: "file",
            filename: attachment.name,
            data: attachment.id,
            mimeType: attachment.contentType ?? "application/octet-stream",
            sourceType: "id",
          },
        ],
      }),
      remove: async (attachment) => {
        sendCommandRef.current({ type: "attachment.delete", attachmentId: attachment.id });
      },
    }),
    [],
  );

  const saveUploadedFile = (attachmentId) => {
    if (pendingImports.includes(attachmentId)) return;
    setUploadError(null);
    setPendingImports((current) => [...current, attachmentId]);
    if (!sendCommand({ type: "attachment.import", attachmentId })) {
      setPendingImports((current) => current.filter((id) => id !== attachmentId));
      setUploadError("Zalava is not connected");
    }
  };

  const onNew = async (message) => {
    const text = messageText(message);
    if (!providerConfigured || !text.trim() || socket.current?.readyState !== WebSocket.OPEN || !conversationId || !canSend || continuing || conversationAction) return;
    const attachments = message.attachments ?? [];
    const attachmentIds = attachments
      .map((attachment) => attachment.content?.find((part) => part.type === "file")?.data ?? attachment.id)
      .filter(Boolean);
    const attachmentNames = attachments.map((attachment) => attachment.name);
    setMessages((current) => [
      ...current,
      { role: "user", content: text.trim(), attachmentNames },
      { role: "assistant", content: "", streaming: true },
    ]);
    sendCommand({ type: "chat.send", conversationId, message: text.trim(), attachmentIds });
  };

  const [evidence, setEvidence] = useState({ runs: [], tools: [] });
  const [evidenceError, setEvidenceError] = useState("");
  const [evidenceAttempt, setEvidenceAttempt] = useState(0);
  const pending = messages.some(message => message.streaming);
  useEffect(() => {
    if (!conversationId || pending) return;
    const controller = new AbortController();
    setEvidence({ runs: [], tools: [] }); setEvidenceError("");
    fetch(`/chat/${encodeURIComponent(conversationId)}/evidence`, { signal: controller.signal })
      .then(response => { if (!response.ok) throw new Error(); return response.json(); })
      .then(setEvidence).catch(error => { if (error.name !== 'AbortError') setEvidenceError('Execution details could not be loaded.'); });
    return () => controller.abort();
  }, [conversationId, pending, evidenceAttempt]);
  const runtimeMessages = useMemo(() => messages.map((message,index) => {
    const run = message.runId ? evidence.runs.find(run => run.id === message.runId) : null;
    const tools = run ? evidence.tools.filter(tool => tool.runId === run.id) : [];
    return { ...message, id: message.runId ?? `${conversationId}-${index}`, execution: run, tools };
  }), [messages,evidence,conversationId]);
  const voiceBusy = isVoiceBusyState(voiceState);
  const runtime = useExternalStoreRuntime({
    messages: runtimeMessages,
    isRunning: messages.at(-1)?.streaming === true,
    isSendDisabled:
      !providerConfigured ||
      status !== "Connected" ||
      !conversationId ||
      !canSend ||
      continuing ||
      Boolean(conversationAction) ||
      voiceBusy,
    convertMessage: (message) => ({
      id: message.id,
      role: message.role,
      content: [{ type: "text", text: message.content }, ...message.tools.map((tool,index) => ({
        type: "tool-call", toolCallId: `${message.runId}-${index}`, toolName: tool.name,
        args: {}, argsText: tool.input ?? "Input unavailable", result: { preview:tool.result,error:tool.error,provider:tool.provider,durationMillis:tool.durationMillis,pendingApproval:tool.pendingApproval,approvalStatus:tool.approvalStatus,actionOutcome:tool.actionOutcome,callNumber:index+1,evidenceId:`approval-tool-${message.runId}-${index}` }, isError: !tool.success,
      }))],
      metadata: { custom: { original: message, execution:message.execution },
        ...(message.execution ? { timing: { streamStartTime:Date.parse(message.execution.at), totalStreamTime:message.execution.durationMillis, totalChunks:0,toolCallCount:message.tools.length } } : {}) },
    }),
    adapters: { attachments: attachmentAdapter },
    onNew,
  });

  const [inspectorOpen, setInspectorOpenState] = useState(() => loadInspectorPreference());
  const [inspectorTab, setInspectorTab] = useState("Details");
  const [selectedMessageId, setSelectedMessageId] = useState(null);
  const [expandedToolId, setExpandedToolId] = useState(null);
  const inspectorTriggerRef = useRef(null);

  const setInspectorOpen = (next, persist = true) => {
    setInspectorOpenState((prev) => {
      const value = typeof next === "function" ? next(prev) : next;
      if (persist) saveInspectorPreference(value);
      return value;
    });
  };

  useEffect(() => {
    setSelectedMessageId(null);
    setExpandedToolId(null);
  }, [conversationId]);

  const inspectMessage = (messageId, toolId = null, triggerElement = null) => {
    if (triggerElement) inspectorTriggerRef.current = triggerElement;
    setSelectedMessageId(messageId);
    setExpandedToolId(toolId);
    setInspectorTab("Details");
    setInspectorOpen(true);
    requestAnimationFrame(() => {
      const target = toolId ? document.getElementById(toolId)?.querySelector("summary") : document.getElementById("inspector-tab-Details");
      target?.focus();
    });
  };

  const closeInspector = () => {
    setInspectorOpen(false);
    const trigger = inspectorTriggerRef.current;
    inspectorTriggerRef.current = null;
    requestAnimationFrame(() => {
      if (trigger && document.contains(trigger)) trigger.focus();
      else document.querySelector(".inspector-toggle")?.focus();
    });
  };

  const assistantMessages = useMemo(
    () => runtimeMessages.filter((message) => message.role === "assistant"),
    [runtimeMessages],
  );
  const lastAssistantIdRef = useRef(null);
  useEffect(() => {
    const latestId = assistantMessages.at(-1)?.id ?? null;
    if (latestId && lastAssistantIdRef.current && latestId !== lastAssistantIdRef.current) {
      setSelectedMessageId(null);
    }
    lastAssistantIdRef.current = latestId;
  }, [assistantMessages]);
  const effectiveSelectedMessageId =
    selectedMessageId && assistantMessages.some((message) => message.id === selectedMessageId)
      ? selectedMessageId
      : (assistantMessages.at(-1)?.id ?? null);

  const approvalPartitions = useMemo(() => {
    const runIds = new Set(
      messages.filter((m) => m.role === "assistant" && m.runId).map((m) => m.runId),
    );
    return partitionApprovals(approvals, conversationId, runIds);
  }, [approvals, conversationId, messages]);

  const playAudio = async (active) => {
    setVoiceError(null);
    setPendingSpeakReply(null);
    setSpeakingMessageId(active.messageId);
    setVoiceState("speaking");
    try {
      await active.audio.play();
    } catch (error) {
      if (audioPlaybackRef.current !== active) return;
      if (error.name === "NotAllowedError") {
        setSpeakingMessageId(null);
        setPendingSpeakReply(active.reply);
        setVoiceError("Browser blocked automatic playback. Press Play reply to listen.");
        setVoiceState("idle");
      } else {
        active.audio.onerror?.();
      }
    }
  };

  const synthesizeAndPlay = async (text, targetConversationId, turnId = null, messageId = null) => {
    const trimmed = text?.trim();
    if (!trimmed || !targetConversationId || voiceMutedRef.current) return;
    stopAudioPlayback(false, true);
    const controller = new AbortController();
    const playbackTurnId = turnId ?? (globalThis.crypto?.randomUUID?.() ?? `playback-${Date.now()}`);
    playbackRequestRef.current = { controller, turnId: playbackTurnId };
    setVoiceError(null);
    setPendingSpeakReply(null);
    setSpeakingMessageId(messageId);
    setVoiceState("speaking");
    const reply = { text: trimmed, conversationId: targetConversationId };
    try {
      const token = xsrfToken();
      const response = await fetch("/chat/voice/speak", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          ...(token ? { "X-XSRF-TOKEN": token } : {}),
        },
        body: JSON.stringify({ conversationId: targetConversationId, text: trimmed, turnId: playbackTurnId }),
        signal: controller.signal,
      });
      if (controller.signal.aborted) return;
      if (!response.ok) {
        const payload = await response.json().catch(() => null);
        throw new Error(voiceErrorMessage(response.status, payload));
      }
      const stream = openStreamingAudio(response, controller.signal);
      let audio;
      let url;
      if (stream) {
        ({ audio, url } = stream);
      } else {
        const blob = await response.blob();
        if (controller.signal.aborted) return;
        url = URL.createObjectURL(blob);
        audio = new Audio(url);
      }
      const active = { audio, url, reply, messageId };
      audioPlaybackRef.current = active;
      audio.onended = () => {
        if (audioPlaybackRef.current === active) stopAudioPlayback(true, false);
      };
      audio.onerror = () => {
        if (audioPlaybackRef.current !== active) return;
        stopAudioPlayback(true);
        setPendingSpeakReply(reply);
        setVoiceError("Audio playback failed. Press Play reply to try again.");
      };
      stream?.finished.catch(() => audio.onerror?.());
      await playAudio(active);
    } catch (error) {
      if (controller.signal.aborted) return;
      setSpeakingMessageId(null);
      setPendingSpeakReply(reply);
      setVoiceError(error.message || "Audio playback failed.");
      setVoiceState("idle");
    }
  };
  synthesizeAndPlayRef.current = synthesizeAndPlay;

  const uploadVoiceTurn = async ({ blob, mimeType, conversationId: targetConversationId, turnId }) => {
    activeVoiceTurnIdRef.current = turnId;
    const controller = new AbortController();
    voiceAbortRef.current = controller;
    setVoiceError(null);
    setPendingVoiceTurn(null);
    setVoiceState("transcribing");
    try {
      const token = xsrfToken();
      const response = await fetch(
        `/chat/voice/transcribe?conversationId=${encodeURIComponent(targetConversationId)}&turnId=${encodeURIComponent(turnId)}`,
        {
          method: "POST",
          headers: {
            "Content-Type": mimeType,
            ...(token ? { "X-XSRF-TOKEN": token } : {}),
          },
          body: blob,
          signal: controller.signal,
        },
      );
      if (!response.ok) {
        const payload = await response.json().catch(() => null);
        if (payload?.code === "PROVIDER_FAILED" || payload?.code === "DEADLINE_EXCEEDED") {
          setPendingVoiceTurn({ blob, mimeType, conversationId: targetConversationId, turnId });
        }
        throw new Error(voiceErrorMessage(response.status, payload));
      }
      const result = await response.json();
      if (controller.signal.aborted || conversationIdRef.current !== targetConversationId) return;
      setPendingVoiceTurn(null);
      const transcript = result.transcript?.trim() ?? "";
      if (!transcript) {
        setVoiceError("I didn't catch any speech. Press Speak and try again.");
        setVoiceState("idle");
        return;
      }
      if (socket.current?.readyState !== WebSocket.OPEN) {
        setVoiceError("Voice transcribed, but chat is disconnected. Reconnect and try again.");
        setVoiceState("idle");
        return;
      }
      setMessages((current) => [
        ...current,
        { role: "user", content: transcript, attachmentNames: [] },
        { role: "assistant", content: "", streaming: true },
      ]);
      pendingVoiceChatRef.current = {
        conversationId: targetConversationId,
        turnId,
        synthesisAvailable: Boolean(result.synthesisAvailable),
      };
      setVoiceState("thinking");
      const sent = sendCommandRef.current({
        type: "chat.send",
        conversationId: targetConversationId,
        message: transcript,
        attachmentIds: [],
        voice: true,
        turnId,
      });
      if (!sent) {
        pendingVoiceChatRef.current = null;
        activeVoiceTurnIdRef.current = null;
        setMessages((current) =>
          current.filter((message, index) => !(index === current.length - 1 && message.streaming && !message.content)),
        );
        setVoiceError("Voice transcribed, but chat is disconnected. Reconnect and try again.");
        setVoiceState("idle");
      }
    } catch (error) {
      if (error.name !== "AbortError") {
        setVoiceError(error instanceof TypeError
          ? "The connection was interrupted. Check the conversation before sending again."
          : error.message || "Zalava could not complete that voice request.");
      }
      if (!controller.signal.aborted) setVoiceState("idle");
    } finally {
      if (voiceAbortRef.current === controller) voiceAbortRef.current = null;
    }
  };

  const value = useMemo(
    () => ({
      messages, runtimeMessages, assistantMessages, evidenceError, retryEvidence: () => setEvidenceAttempt(value => value+1),
      inspectorOpen, setInspectorOpen, inspectorTab, setInspectorTab,
      selectedMessageId: effectiveSelectedMessageId, setSelectedMessageId, expandedToolId, setExpandedToolId,
      inspectMessage, closeInspector, inspectorTriggerRef,
      memoryReviews, memoryDecision, memoryFeedback,
      decideMemory: async (proposalId, decision) => {
        if (memoryDecision) return;
        setMemoryDecision(proposalId); setMemoryFeedback("");
        try {
          const token = document.cookie.split('; ').find(value => value.startsWith('XSRF-TOKEN='))?.slice('XSRF-TOKEN='.length);
          const response = await fetch(`/api/memory-proposals/${encodeURIComponent(proposalId)}/${decision}`, {
            method: 'POST', headers: token ? { 'X-XSRF-TOKEN': decodeURIComponent(token) } : {},
          });
          if (!response.ok) throw new Error('Memory decision could not be saved. Refresh proposals and try again.');
          setMemoryReviews(reviews => reviews.filter(review => review.proposalId !== proposalId));
          setMemoryFeedback(decision === 'approve' ? 'Memory approved and stored.' : 'Proposal rejected.');
        } catch (error) { setMemoryFeedback(error.message); }
        finally { setMemoryDecision(null); }
      },
      documentProcessing,
      origin, canSend, canContinue, continuing, commandError,
      status,
      conversationAction, conversationNotice,
      reconnect: () => {
        if (status === "Connecting") return;
        selectedConversation.current = null;
        setConversationId(null);
        setApprovals({});
        setPermissionFeedback("");
        setStatus("Connecting"); setCommandError(null);
        setConversationNotice("");
        setConnectionAttempt(attempt => attempt + 1);
      },
      conversationId,
      conversationIds,
      conversationSummaries,
      jobs,
      approvals: approvalPartitions.allPending,
      approvalPartitions,
      imports,
      uploadError,
      saveUploadedFile,
      uploadedFiles,
      pendingImports,
      permissionFeedback,
      decideApproval: (jobId, requestId, decision) => {
        setPermissionFeedback("");
        if (sendCommand({ type: approvals[requestId]?.direct ? "permission.decide" : "approval.decide", jobId, requestId, decision })) {
          setApprovals((current) => ({ ...current, [requestId]: { ...current[requestId], submitting: true, pendingDecision: decision } }));
        } else setCommandError("Zalava is not connected");
      },
      continueConversation: () => {
        setCommandError(null);
        if (sendCommand({ type: "chat.continue", conversationId, destination: "web" })) setContinuing(true);
        else setCommandError("Zalava is not connected");
      },
      selectConversation: (id) => changeConversation("select", { type: "chat.select", conversationId: id }, "Loading conversation…"),
      createConversation: () => changeConversation("create", { type: "chat.create" }, "Creating conversation…"),
      renameConversation: (title) => changeConversation("rename", { type: "chat.rename", conversationId, title }, "Saving conversation name…"),
      voiceStatus,
      voiceState,
      voiceBusy,
      voiceMuted,
      voiceError,
      pendingSpeakReply,
      pendingVoiceTurn,
      speakingMessageId,
      voiceBarRef,
      pttButtonRef,
      dismissVoiceError: () => {
        stopAudioPlayback(true);
        restoreVoiceFocus();
        setVoiceError(null);
        setPendingSpeakReply(null);
        setPendingVoiceTurn(null);
      },
      retryVoiceTurn: async () => {
        if (!pendingVoiceTurn || voiceBusy) return;
        voiceCancelledRef.current = false;
        await uploadVoiceTurn(pendingVoiceTurn);
      },
      toggleVoiceMute: () => {
        const next = !voiceMutedRef.current;
        voiceMutedRef.current = next;
        setVoiceMuted(next);
        if (next) {
          stopAudioPlayback(true);
          if (pendingSpeakReply) {
            setPendingSpeakReply(null);
            setVoiceError(null);
          }
        }
      },
      retryPlayback: () => {
        if (voiceMutedRef.current || !pendingSpeakReply) return;
        const active = audioPlaybackRef.current;
        if (active?.reply === pendingSpeakReply) {
          void playAudio(active);
        } else {
          void synthesizeAndPlay(pendingSpeakReply.text, pendingSpeakReply.conversationId);
        }
      },
      stopAudioPlayback: () => stopAudioPlayback(true, true),
      playReplyAudio: async (
        text,
        targetConversationId = conversationIdRef.current,
        turnId = null,
        messageId = null,
      ) => {
        if (
          voiceMutedRef.current ||
          voicePreparingRef.current ||
          mediaRecorderRef.current?.recorder?.state === "recording" ||
          isVoiceBusyState(voiceState)
        ) {
          return;
        }
        await synthesizeAndPlay(text, targetConversationId, turnId, messageId);
      },
      startPushToTalk: async () => {
        if (voiceState === "listening") {
          mediaRecorderRef.current?.recorder?.stop();
          return;
        }
        if (voicePreparingRef.current || (voiceState !== "idle" && voiceState !== "speaking")) return;
        const activeConversation = conversationIdRef.current;
        if (!activeConversation || !providerConfigured || !canSend) return;
        if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === "undefined") {
          setVoiceError("Microphone capture is not supported in this browser.");
          return;
        }
        voicePreparingRef.current = true;
        stopAudioPlayback(false, true);
        setVoiceError(null);
        setPendingSpeakReply(null);
        setPendingVoiceTurn(null);
        voiceCancelledRef.current = false;
        setVoiceState("preparing");
        let stream;
        try {
          try {
            stream = await navigator.mediaDevices.getUserMedia(MICROPHONE_CONSTRAINTS);
          } catch (constraintError) {
            if (constraintError?.name === "OverconstrainedError" || constraintError?.name === "TypeError") {
              stream = await navigator.mediaDevices.getUserMedia({ audio: true });
            } else {
              throw constraintError;
            }
          }
        } catch {
          voicePreparingRef.current = false;
          setVoiceState("idle");
          setVoiceError("Microphone access was denied. Allow microphone access and try again.");
          return;
        }
        voicePreparingRef.current = false;
        if (voiceCancelledRef.current || conversationIdRef.current !== activeConversation) {
          stream.getTracks?.().forEach((track) => track.stop());
          setVoiceState("idle");
          return;
        }
        const preferredMime = preferredRecorderMimeType(voiceStatus?.acceptedInputMediaTypes ?? []);
        let recorder;
        try {
          recorder = preferredMime ? new MediaRecorder(stream, { mimeType: preferredMime }) : new MediaRecorder(stream);
        } catch {
          recorder = new MediaRecorder(stream);
        }
        const chunks = [];
        recorder.ondataavailable = (event) => {
          if (event.data && event.data.size > 0) chunks.push(event.data);
        };
        recorder.onstop = async () => {
          stream.getTracks?.().forEach((track) => track.stop());
          mediaRecorderRef.current = null;
          if (voiceCancelledRef.current) {
            restoreVoiceFocus();
            setVoiceState("idle");
            return;
          }
          const mimeType = recorder.mimeType || preferredMime || "audio/webm";
          const blob = new Blob(chunks, { type: mimeType });
          if (blob.size === 0) {
            restoreVoiceFocus();
            setVoiceError("No audio was captured. Press Speak and try again.");
            setVoiceState("idle");
            return;
          }
          const turnId = globalThis.crypto?.randomUUID?.() ?? `voice-${Date.now()}`;
          await uploadVoiceTurn({ blob, mimeType, conversationId: activeConversation, turnId });
        };
        mediaRecorderRef.current = { recorder, stream };
        setVoiceState("listening");
        recorder.start();
      },
      stopPushToTalk: () => {
        if (mediaRecorderRef.current?.recorder?.state === "recording") {
          mediaRecorderRef.current.recorder.stop();
        }
      },
      cancelVoice: () => {
        restoreVoiceFocus();
        voiceCancelledRef.current = true;
        voicePreparingRef.current = false;
        if (mediaRecorderRef.current?.recorder?.state === "recording") {
          try {
            mediaRecorderRef.current.recorder.stop();
          } catch {
            /* ignore */
          }
        }
        mediaRecorderRef.current?.stream?.getTracks?.().forEach((track) => track.stop());
        mediaRecorderRef.current = null;
        voiceAbortRef.current?.abort();
        const pendingVoice = pendingVoiceChatRef.current;
        pendingVoiceChatRef.current = null;
        if (pendingVoice) {
          setMessages((current) =>
            current.filter((message, index) => !(index === current.length - 1 && message.streaming && !message.content)),
          );
        }
        stopAudioPlayback(false, true);
        setSpeakingMessageId(null);
        setPendingVoiceTurn(null);
        const turnId = pendingVoice?.turnId ?? activeVoiceTurnIdRef.current;
        activeVoiceTurnIdRef.current = null;
        requestVoiceCancellation(turnId);
        setVoiceState("idle");
      },
    }),
    [messages, runtimeMessages, assistantMessages, effectiveSelectedMessageId, evidenceError, inspectorOpen, inspectorTab, expandedToolId, memoryReviews, memoryDecision, memoryFeedback, documentProcessing, status, conversationId, conversationIds, conversationSummaries, jobs, approvals, approvalPartitions, imports, uploadedFiles, pendingImports, uploadError, origin, canSend, canContinue, continuing, commandError, conversationAction, conversationNotice, permissionFeedback, voiceStatus, voiceState, voiceBusy, voiceMuted, voiceError, pendingSpeakReply, pendingVoiceTurn, speakingMessageId],
  );

  return (
    <AssistantRuntimeProvider runtime={runtime}>
      <ZalavaChatContext.Provider value={value}>
        <AttachmentErrorReporter onError={setUploadError} />
        {children}
      </ZalavaChatContext.Provider>
    </AssistantRuntimeProvider>
  );
}

function formatDuration(value) {
  if (!Number.isFinite(value) || value < 0) return "Timing unavailable";
  const ms = Math.round(value); const minutes = Math.floor(ms / 60000); const seconds = Math.floor(ms % 60000 / 1000); const remainder = ms % 1000;
  return [minutes && `${minutes} min`, seconds && `${seconds} s`, (remainder || !ms) && `${remainder} ms`].filter(Boolean).join(" ");
}
function ResponseTable({children}) {
  const region = useRef(null);
  const [overflow, setOverflow] = useState(false);
  useEffect(() => {
    const element = region.current;
    const update = () => setOverflow(element.scrollWidth > element.clientWidth + 1);
    const observer = new ResizeObserver(update);
    observer.observe(element);
    if (element.firstElementChild) observer.observe(element.firstElementChild);
    update();
    return () => observer.disconnect();
  }, [children]);
  return <div className="answer-table-wrap">{overflow && <p className="answer-table-hint">Scroll for more columns →</p>}<div ref={region} className="answer-table" role="region" aria-label={overflow ? "Response table, scroll for more columns" : "Response table"} tabIndex={0}><table>{children}</table></div></div>;
}

function MessageText({text}) {
  return <Markdown remarkPlugins={[remarkGfm]} allowedElements={["p","strong","em","code","pre","ul","ol","li","blockquote","a","h1","h2","h3","h4","h5","h6","table","thead","tbody","tr","th","td","del","br"]} components={{table:ResponseTable, a:({href,children}) => <a href={href} rel="noopener noreferrer">{children}</a>}}>{text}</Markdown>;
}
function friendlyAction(value = "") {
  const label = value.split("/").at(-1).replace(/([a-z0-9])([A-Z])/g, "$1 $2").replace(/[_.]/g, " ").toLowerCase().replace(/\bapi\b/g, "API");
  return label.charAt(0).toUpperCase() + label.slice(1);
}
function approvalOutcome(tool) {
  if (tool.actionOutcome === "unknown") return "action outcome is unavailable. Check its state before retrying.";
  if (providerReturnedSuccess(tool)) return "the provider returned success; external effects were not independently verified.";
  return ({failed:"failed after approval.",denied:"permission denied or revoked.",unknown:"approval outcome is unavailable."}[tool.approvalStatus] ?? "approval outcome is unknown.");
}
const HIDDEN_TEXT = () => null;
function ConversationAnswer() {
  const {
    approvalPartitions,
    status,
    decideApproval,
    inspectorOpen,
    inspectorTab,
    selectedMessageId,
    inspectMessage,
    closeInspector,
    voiceStatus,
    voiceState,
    voiceBusy,
    speakingMessageId,
    voiceMuted,
    playReplyAudio,
    conversationId,
  } = useContext(ZalavaChatContext);
  const state = useAuiState(s => s.message);
  const original = state.metadata.custom.original ?? {id:state.id,role:state.role,content:state.content.filter(part => part.type === "text").map(part => part.text).join(""),streaming:state.status?.type === "running",tools:[]};
  const timing = useMessageTiming();
  const run = original.execution;
  const runApprovals = original.role === "assistant" && original.runId ? (approvalPartitions.byRunId.get(original.runId) ?? []) : [];
  const trustedSurfaceRef = original.role === "assistant" && !original.streaming ? extractTrustedSurfaceRef(original.tools) : null;
  const isInspected = inspectorOpen && inspectorTab === "Details" && selectedMessageId === original.id;
  return <MessagePrimitive.Root asChild><article aria-label={original.role === "user" ? "Your message" : "Zalava response"} className={`message ${original.role} ${original.failure ? "failure" : ""} ${isInspected ? "message--inspected" : ""}`}>
    <header className="answer-heading">{original.role === "assistant" && <span className="answer-timing">{original.streaming ? "Responding…" : formatDuration(timing?.totalStreamTime)}</span>}</header>
    {original.streaming && !original.content && <p className="assistant-pending" role="status">Zalava is responding…</p>}
    <div className="answer-content"><MessagePrimitive.Parts components={{Text:MessageText,tools:{Fallback:HIDDEN_TEXT}}}/></div>
    {runApprovals.length > 0 && <div className="inline-approval-group">{runApprovals.map((approval) => <InlineApprovalCard key={approval.requestId} approval={approval} connected={status === "Connected"} onDecide={decideApproval} />)}</div>}
    {trustedSurfaceRef && <ZalavaA2uiSurface kind={trustedSurfaceRef.kind} moduleId={trustedSurfaceRef.moduleId} embedded />}
    {original.role === "assistant" && original.tools?.some(hasActionUpdate) && <div className="approval-updates"><strong>Action updates</strong>{original.tools.map((tool,index) => hasActionUpdate(tool) && <p className="approval-outcome" role="status" key={`${tool.name}-${index}`}>Action {index+1} · {friendlyAction(tool.name)}: {approvalOutcome(tool)} <a href={`#approval-tool-${original.runId}-${index}`} onClick={(event) => { event.preventDefault(); inspectMessage(original.id, `approval-tool-${original.runId}-${index}`, event.currentTarget); }}>View action {index+1} details</a></p>)}</div>}
    {original.attachmentNames?.map(name => <span className="attachment-chip" key={name}>{name}</span>)}
    {original.jobIds?.map(id => <a href={`/jobs/${id}`} key={id}>View task</a>)}
    {original.role === "assistant" && !original.streaming && (
      <div className="answer-footer">
        <button
          className={`answer-details-toggle ${isInspected ? "is-active" : ""}`}
          type="button"
          aria-label="Execution details"
          aria-expanded={isInspected}
          aria-controls="chat-inspector"
          data-run-id={run?.id ?? original.runId ?? ""}
          onClick={(event) => {
            if (isInspected) closeInspector();
            else inspectMessage(original.id, null, event.currentTarget);
          }}
        >
          <span aria-hidden="true">ⓘ</span>
          <span>Details</span>
        </button>
        {voiceStatus?.synthesisAvailable && original.content && (
          <button
            className={`answer-details-toggle answer-speak-toggle ${speakingMessageId === original.id ? "is-active" : ""}`}
            type="button"
            disabled={voiceBusy || voiceMuted}
            title={voiceMuted ? "Unmute audio to play replies" : undefined}
            onClick={() => playReplyAudio(original.content, conversationId, null, original.id)}
          >
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5" /><path d="M15.54 8.46a5 5 0 0 1 0 7.07" /></svg>
            <span>{speakingMessageId === original.id ? "Playing…" : "Play aloud"}</span>
          </button>
        )}
      </div>
    )}
  </article></MessagePrimitive.Root>;
}

function Chat() {
  const [fileOptionsOpen, setFileOptionsOpen] = useState(false);
  const fileOptionsRef = useRef(null);
  useEffect(() => {
    if (!fileOptionsOpen) return;
    const closeOutside = (event) => {
      if (!fileOptionsRef.current?.contains(event.target)) setFileOptionsOpen(false);
    };
    const closeOnEscape = (event) => {
      if (event.key === "Escape") {
        setFileOptionsOpen(false);
        fileOptionsRef.current?.querySelector(".composer-options-toggle")?.focus();
      }
    };
    document.addEventListener("pointerdown", closeOutside);
    document.addEventListener("keydown", closeOnEscape);
    return () => {
      document.removeEventListener("pointerdown", closeOutside);
      document.removeEventListener("keydown", closeOnEscape);
    };
  }, [fileOptionsOpen]);
  const {
    origin, canSend, canContinue, continuing, commandError, continueConversation,
    conversationAction, conversationNotice, reconnect,
    messages, assistantMessages, evidenceError, retryEvidence,
    inspectorOpen, setInspectorOpen, inspectorTab, setInspectorTab,
    selectedMessageId, setSelectedMessageId, expandedToolId, setExpandedToolId,
    closeInspector, inspectorTriggerRef,
    memoryReviews, memoryDecision, memoryFeedback, decideMemory,
    documentProcessing,
    status,
    conversationId,
    conversationIds,
    conversationSummaries,
    jobs,
    approvals,
    approvalPartitions,
    imports,
    uploadError,
    saveUploadedFile,
    uploadedFiles,
    pendingImports,
    decideApproval,
    permissionFeedback,
    selectConversation,
    createConversation,
    renameConversation,
    voiceStatus,
    voiceState,
    voiceBusy,
    voiceMuted,
    voiceError,
    pendingSpeakReply,
    pendingVoiceTurn,
    voiceBarRef,
    pttButtonRef,
    dismissVoiceError,
    retryVoiceTurn,
    toggleVoiceMute,
    retryPlayback,
    stopAudioPlayback,
    playReplyAudio,
    startPushToTalk,
    stopPushToTalk,
    cancelVoice,
  } = useContext(ZalavaChatContext);
  const revealedApprovals = useRef(new Set());
  const revealedMemories = useRef(new Set());
  useEffect(() => {
    const newUnassociated = approvalPartitions.unassociated.some(
      (item) => !revealedApprovals.current.has(item.requestId),
    );
    approvalPartitions.unassociated.forEach((item) => revealedApprovals.current.add(item.requestId));
    const newMemory = memoryReviews.some(review => !revealedMemories.current.has(review.proposalId));
    memoryReviews.forEach(review => revealedMemories.current.add(review.proposalId));
    if (newUnassociated || newMemory) {
      setInspectorTab(newUnassociated ? "Run" : "Context");
      setInspectorOpen(true, false);
    }
  }, [approvalPartitions.unassociated, memoryReviews]);
  const selectedSummary = conversationSummaries.find((entry) => entry.id === conversationId);
  const [conversationName, setConversationName] = useState("");
  useEffect(() => setConversationName(selectedSummary?.title ?? "New conversation"), [conversationId, selectedSummary?.title]);
  const [sidebarOpen, setSidebarOpen] = useState(() =>
    typeof window !== "undefined" && window.matchMedia("(min-width: 1025px)").matches
      ? readSidebarPreference(window.localStorage, true)
      : false,
  );
  const sidebarToggleRef = useRef(null);
  const toggleSidebar = () => {
    setSidebarOpen((current) => {
      const next = !current;
      if (window.matchMedia("(min-width: 1025px)").matches) {
        writeSidebarPreference(window.localStorage, next);
        if (next && window.matchMedia("(max-width: 1279px)").matches && inspectorOpen) {
          setInspectorOpen(false, false);
        }
      }
      return next;
    });
  };
  const closeSidebar = () => {
    setSidebarOpen(false);
    if (window.matchMedia("(min-width: 1025px)").matches) {
      writeSidebarPreference(window.localStorage, false);
    } else {
      sidebarToggleRef.current?.focus();
    }
  };
  const handleSelectConversation = (id) => {
    selectConversation(id);
    if (window.matchMedia("(max-width: 1024px)").matches) {
      setSidebarOpen(false);
      sidebarToggleRef.current?.focus();
    }
  };
  useEffect(() => {
    const mq = window.matchMedia("(min-width: 1025px)");
    const onViewportChange = (event) => {
      setSidebarOpen(event.matches ? readSidebarPreference(window.localStorage, true) : false);
    };
    mq.addEventListener?.("change", onViewportChange);
    return () => mq.removeEventListener?.("change", onViewportChange);
  }, []);
  useEffect(() => {
    if (inspectorOpen && window.matchMedia("(min-width: 1025px) and (max-width: 1279px)").matches) {
      setSidebarOpen(false);
    }
  }, [inspectorOpen]);
  const aui = useAui();
  const historyIndex = useRef(-1);
  const preservedDraft = useRef("");
  const promptHistory = messages
    .filter((message) => message.role === "user")
    .map((message) => message.content);
  const recallPrompt = (event) => {
    if (event.key !== "ArrowUp" && event.key !== "ArrowDown") return;
    if (!event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || promptHistory.length === 0) return;
    event.preventDefault();
    if (event.key === "ArrowUp") {
      const next = Math.min(historyIndex.current + 1, promptHistory.length - 1);
      if (historyIndex.current === -1) preservedDraft.current = aui.composer.getState().text;
      historyIndex.current = next;
      aui.composer.setText(promptHistory[promptHistory.length - 1 - next]);
    } else if (historyIndex.current > 0) {
      const next = historyIndex.current - 1;
      historyIndex.current = next;
      aui.composer.setText(promptHistory[promptHistory.length - 1 - next]);
    } else if (historyIndex.current === 0) {
      historyIndex.current = -1;
      aui.composer.setText(preservedDraft.current);
    }
  };

  const messagesRef = useRef(null);
  const followLatest = useRef(true);
  const lastScrollTop = useRef(0);
  useEffect(() => {
    followLatest.current = true;
    const panel = messagesRef.current;
    if (panel) panel.scrollTop = panel.scrollHeight;
  }, [conversationId]);
  useEffect(() => {
    const panel = messagesRef.current;
    if (!panel) return;
    // A new authored question resumes following; scrolling up while streaming pauses it.
    if (messages.at(-2)?.role === 'user' && messages.at(-1)?.streaming && !messages.at(-1)?.content) followLatest.current = true;
    if (followLatest.current) panel.scrollTop = panel.scrollHeight;
  }, [messages]);
  useEffect(() => {
    const panel=messagesRef.current;
    const list=panel?.querySelector(".message-list");
    if (!list) return;
    const observer=new ResizeObserver(() => { if (followLatest.current) panel.scrollTop=panel.scrollHeight; });
    observer.observe(list);
    return () => observer.disconnect();
  }, []);
  useEffect(() => {
    if (inspectorOpen && window.matchMedia('(max-width: 1023px)').matches) {
      document.getElementById('chat-inspector')?.scrollIntoView({ block: 'start' });
      document.getElementById(`inspector-tab-${inspectorTab}`)?.focus({ preventScroll: true });
    }
  }, [inspectorOpen, inspectorTab]);
  useEffect(() => {
    if (!inspectorOpen) return;
    const onKeyDown = (event) => {
      if (event.key !== "Escape") return;
      const inspector = document.getElementById("chat-inspector");
      if (window.matchMedia("(max-width: 1023px)").matches || inspector?.contains(document.activeElement)) {
        event.preventDefault();
        closeInspector();
      }
    };
    document.addEventListener("keydown", onKeyDown);
    return () => document.removeEventListener("keydown", onKeyDown);
  }, [inspectorOpen]);

  const pending = messages.some((message) => message.streaming);
  const failure = messages.findLast((message) => message.failure);
  const voiceReady = isVoiceInputReady({
    voiceStatus,
    providerConfigured,
    status,
    conversationId,
    canSend,
    continuing,
    pending,
    conversationAction,
    voiceBusy,
  });
  const activeVoiceLabel = voiceStatusLabel(voiceState);



  const focusApprovalCard = (requestId) => {
    const el = document.getElementById(`approval-card-${requestId}`);
    if (!el) return;
    const reduced = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    el.scrollIntoView({ behavior: reduced ? "auto" : "smooth", block: "center" });
    (el.querySelector("button:not(:disabled)") ?? el).focus();
  };

  return (
    <main className="zalava-chat" aria-label="Zalava conversation">
      <header>
        <div>
          <h1>Chat</h1>
        </div>
        <output className="zalava-status" data-state={status === "Connected" ? "success" : status === "Connecting" ? "connecting" : "error"} aria-label="Chat connection" aria-live="polite">{status}</output>
      </header>
      {(status === "Disconnected" || status === "Connection error") && <section className="connection-recovery" role="alert">
        <p>Chat is disconnected. Your unsent message is kept below. Reconnect to load the latest conversation before sending.</p>
        <button className="zalava-button" type="button" onClick={reconnect}>Reconnect</button>
      </section>}
      {conversationAction && <p className="chat-action-status" role="status">{conversationAction}</p>}
      {!conversationAction && conversationNotice && <p className="chat-action-status" role="status">{conversationNotice}</p>}
      {!providerConfigured && <section id="model-setup" className="provider-notice" aria-label="Model setup" role="status">
        <strong>Model not configured</strong>
        <p>Chat is disabled until a model provider is configured. The connection alone does not mean a model is ready.</p>
        {providerSetupAllowed ? <a className="zalava-button" href="/settings?section=provider">Set up a provider</a> : <p>Ask your workspace administrator to configure a provider.</p>}
      </section>}
      {providerConfigured && !conversationId && status === "Connected" && <p className="chat-action-status" role="status">Loading your conversations…</p>}
      <div className="conversation-toolbar">
        <div className="conversation-toolbar-left">
          <button
            ref={sidebarToggleRef}
            className={`zalava-button zalava-button--secondary conversation-sidebar-toggle ${sidebarOpen ? "is-active" : ""}`}
            type="button"
            aria-expanded={sidebarOpen}
            aria-controls="chat-conversations"
            onClick={toggleSidebar}
          >
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><rect width="18" height="18" x="3" y="3" rx="2" /><path d="M9 3v18" /></svg>
            <span>Conversations</span>
          </button>
          <div className="conversation-current" data-active-conversation={conversationId ?? ""}>
            <span className="conversation-current-title">{selectedSummary?.title ?? (conversationId ? "Saved conversation" : providerConfigured && status === "Connected" ? "Loading conversation…" : "Start a conversation")}</span>
            {selectedSummary && <span className="conversation-current-date">{conversationDate(selectedSummary.updatedAt ?? selectedSummary.createdAt)}</span>}
          </div>
        </div>
        <div className="conversation-toolbar-actions">
          <button className="zalava-button zalava-button--secondary" type="button" aria-label="New conversation" onClick={createConversation} disabled={!providerConfigured || !conversationId || status !== "Connected" || pending || voiceBusy || continuing || Boolean(conversationAction)}>New chat</button>
          {conversationId && <details className="conversation-options">
            <summary aria-label="Conversation options">Options</summary>
            <form onSubmit={(event) => { event.preventDefault(); if (conversationName.trim()) renameConversation(conversationName.trim()); }}>
              <label htmlFor="conversation-name">Conversation name</label>
              <input id="conversation-name" className="zalava-field" value={conversationName} maxLength={120} onChange={(event) => setConversationName(event.target.value)} disabled={pending || voiceBusy || Boolean(conversationAction) || status !== "Connected"} />
              <button className="zalava-button zalava-button--secondary" type="submit" disabled={!conversationName.trim() || pending || voiceBusy || Boolean(conversationAction) || status !== "Connected"}>Save name</button>
            </form>
          </details>}
          <button className="zalava-button zalava-button--secondary inspector-toggle" type="button" aria-label="Workspace details" aria-expanded={inspectorOpen} aria-controls="chat-inspector" onClick={(event) => {
            if (!inspectorOpen) {
              inspectorTriggerRef.current = event.currentTarget;
              if (!selectedMessageId && inspectorTab === "Details") setInspectorTab("Run");
              setInspectorOpen(true);
            } else {
              closeInspector();
            }
          }}>{inspectorOpen ? "Hide workspace" : "Workspace"}</button>
        </div>
      </div>
      {memoryReviews.length > 0 && <p className="memory-review-shortcut"><button className="zalava-button zalava-button--secondary" type="button" onClick={() => { setInspectorOpen(true, false); setInspectorTab("Context"); }}>Review {memoryReviews.length} memory proposal{memoryReviews.length === 1 ? "" : "s"}</button></p>}
      {approvals.length > 0 && <div className="permission-shortcut" role="status" data-testid="pending-approvals-banner">
        <span>{approvals.length} pending permission{approvals.length === 1 ? "" : "s"}</span>
        {approvals.some((item) => item.conversationId === conversationId) && <button className="zalava-button" type="button" onClick={() => {
          const target = approvals.find((item) => item.conversationId === conversationId);
          if (target) focusApprovalCard(target.requestId);
        }}>Jump to approval</button>}
        {approvalPartitions.otherConversations.length > 0 && <button className="zalava-button zalava-button--secondary" type="button" onClick={() => selectConversation(approvalPartitions.otherConversations[0].conversationId)}>Open conversation ({approvalPartitions.otherConversations.length})</button>}
        {approvalPartitions.unassociated.length > 0 && <button className="zalava-button zalava-button--secondary" type="button" onClick={() => { setInspectorOpen(true, false); setInspectorTab("Run"); }}>Review permissions</button>}
      </div>}
      <div className={`chat-workspace ${sidebarOpen ? "sidebar-open" : ""} ${inspectorOpen ? "inspector-open" : ""}`}>
      <ConversationSidebar
        open={sidebarOpen}
        conversationIds={conversationIds}
        conversationSummaries={conversationSummaries}
        activeConversationId={conversationId}
        approvals={approvals}
        disabled={!providerConfigured || !conversationId || pending || voiceBusy || continuing || Boolean(conversationAction) || status !== "Connected"}
        loading={providerConfigured && !conversationId && status === "Connected"}
        formatDate={conversationDate}
        onSelect={handleSelectConversation}
        onClose={closeSidebar}
      />
      <div className="chat-primary">
      <ChatAppSurfaces />
      {origin !== "web" && <section className="channel-history" aria-label="Channel conversation">
        <h2>{origin} history</h2>
        <p>This history is read-only. Continue in a separate private web conversation to send a message.</p>
        {canContinue ? <>
          <label htmlFor="continuation-destination">Continue in</label>
          <select id="continuation-destination" className="zalava-field" disabled={!providerConfigured || continuing}><option value="web">Private web chat</option></select>
          <button className="zalava-button" type="button" onClick={continueConversation} disabled={!providerConfigured || continuing || status !== "Connected"}>{continuing ? "Continuing…" : "Continue conversation"}</button>
        </> : <p>Continuation is unavailable for this channel identity or destination.</p>}
      </section>}
      {commandError && commandError !== failure?.content && <section className="connection-recovery" role="alert">
        <p>{commandError}</p>
        <button className="zalava-button" type="button" onClick={reconnect} disabled={status === "Connecting"}>Reconnect</button>
      </section>}
      <section ref={messagesRef} onScroll={(event) => { const el = event.currentTarget; if(el.scrollTop < lastScrollTop.current - 2) followLatest.current=false; if(el.scrollHeight-el.scrollTop-el.clientHeight<80) followLatest.current=true; lastScrollTop.current=el.scrollTop; }} onToggleCapture={() => { followLatest.current=false; }} className="messages" aria-live="polite" aria-label="Conversation messages" aria-busy={pending || voiceBusy}>
        {messages.length === 0 && !(providerConfigured && !conversationId && status === "Connected") && <div className="chat-empty"><h2>What would you like to work on?</h2><p>{providerConfigured ? "Ask a question, explore your knowledge or start a task. Work and permissions will appear in workspace details." : "Set up a model to start your first conversation. Your workspace is ready for you to explore."}</p></div>}
        <div className="message-list"><ThreadPrimitive.Messages>{() => <ConversationAnswer />}</ThreadPrimitive.Messages>
        {approvalPartitions.inlineUnattached.length > 0 && <div className="inline-approval-group inline-approval-group--thread">{approvalPartitions.inlineUnattached.map((approval) => <InlineApprovalCard key={approval.requestId} approval={approval} connected={status === "Connected"} onDecide={decideApproval} />)}</div>}
        {permissionFeedback && ![...approvalPartitions.inlineUnattached, ...Array.from(approvalPartitions.byRunId.values()).flat()].some((item) => item.outcomeMessage === permissionFeedback) && <p className="inline-approval-feedback" role="status">{permissionFeedback}</p>}
        {evidenceError && !(inspectorOpen && inspectorTab === "Details") && <p role="alert">{evidenceError} <button type="button" onClick={retryEvidence}>Retry details</button></p>}</div>
      </section>

      {failure && <p role="alert">{failure.content}</p>}
      <div className="sr-only" aria-live="polite" aria-atomic="true">{activeVoiceLabel}</div>
      <div className="sr-only" role="alert">{voiceError ?? ""}</div>
      {(voiceState !== "idle" || voiceError || pendingSpeakReply || pendingVoiceTurn) && (
        <section
          ref={voiceBarRef}
          className={`voice-status-bar ${voiceError ? "is-error" : ""}`}
          data-testid="voice-status-bar"
        >
          <span className="voice-status-text">{voiceError || activeVoiceLabel}</span>
          <div className="voice-status-actions">
            {pendingVoiceTurn && voiceState === "idle" && (
              <button
                className="zalava-button"
                type="button"
                onClick={retryVoiceTurn}
              >
                Retry
              </button>
            )}
            {pendingSpeakReply && (
              <button
                className="zalava-button"
                type="button"
                onClick={retryPlayback}
              >
                Play reply
              </button>
            )}
            {voiceState === "speaking" && (
              <button className="zalava-button zalava-button--secondary" type="button" onClick={stopAudioPlayback}>
                Stop audio
              </button>
            )}
            {isVoiceBusyState(voiceState) && (
              <button className="zalava-button zalava-button--secondary" type="button" onClick={cancelVoice}>
                {voiceState === "listening" ? "Discard recording" : "Cancel"}
              </button>
            )}
            {voiceError && voiceState === "idle" && (
              <button className="zalava-button zalava-button--secondary" type="button" onClick={dismissVoiceError}>
                Dismiss
              </button>
            )}
          </div>
        </section>
      )}
      {canSend && <ComposerPrimitive.Root data-testid="composer" className="composer">
        <fieldset className="composer-fields" disabled={!providerConfigured} aria-describedby={!providerConfigured ? "model-setup" : undefined}>
        <label className="sr-only" htmlFor="message">Message Zalava</label>
        <ComposerPrimitive.AttachmentDropzone data-testid="attachment-dropzone" className="composer-dropzone">
          <ComposerPrimitive.Attachments>
            {({ attachment }) => (
              <AttachmentPrimitive.Root className="attachment-chip">
                <span className="attachment-name" title={attachment.name}><AttachmentPrimitive.Name /></span>
                {uploadedFiles.find((file) => file.attachmentId === attachment.id)?.sourceId ? <a href={`/knowledge/${uploadedFiles.find((file) => file.attachmentId === attachment.id).sourceId}`}>Open in Knowledge</a> : <button type="button" className="zalava-button zalava-button--secondary" disabled={attachment.status.type === "running" || pendingImports.includes(attachment.id)} onClick={() => saveUploadedFile(attachment.id)}>{pendingImports.includes(attachment.id) ? "Saving…" : "Save to knowledge"}</button>}
                <AttachmentPrimitive.Remove className="zalava-button zalava-button--secondary" aria-label="Remove">Remove</AttachmentPrimitive.Remove>
              </AttachmentPrimitive.Root>
            )}
          </ComposerPrimitive.Attachments>
          <div className="attachments" aria-label="Attachments">
            <ComposerPrimitive.Input
              id="message"
              aria-label="Message Zalava"
              rows={1}
              className="zalava-field"
              placeholder={providerConfigured ? "Message Zalava" : "Configure a provider to start chatting"}
              onKeyDown={recallPrompt}
              onChange={() => {
                historyIndex.current = -1;
              }}
            />
          </div>
        </ComposerPrimitive.AttachmentDropzone>
        <div className="composer-actions">
          <div className="composer-actions-left">
          <div className="composer-options" ref={fileOptionsRef}>
            <button className="zalava-button zalava-button--secondary composer-options-toggle" type="button" aria-label="File options" title="Attach files" aria-expanded={fileOptionsOpen} aria-controls="composer-file-options" onClick={() => setFileOptionsOpen((open) => !open)}>
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true"><path d="m8 12 7-7a3 3 0 0 1 4 4L9 19a5 5 0 0 1-7-7L13 1" /></svg>
            </button>
            <div id="composer-file-options" className="composer-options-menu" role="group" aria-label="Attach files" hidden={!fileOptionsOpen}>
              <p className="composer-help" id="composer-help">Alt+↑/↓ recalls sent messages.</p>
              <div className="document-processing-notice" role="status">
                {documentProcessing === null ? <p>Checking document-processing support…</p> : documentProcessing ? <p>An active document-processing module can read attached files. Supported formats depend on that module; unreadable files show an error. Up to 5 files, 5 MB each; large extracted documents may need smaller parts.</p> : <><strong>A document-processing module is needed to read files.</strong><p>Files can be stored now. Reading attachments and processing Knowledge imports need an installed, configured and active module.</p>{providerSetupAllowed ? <a href="/modules">Find a document-processing module</a> : <p>Ask your workspace administrator to install and start a document-processing module.</p>}</>}
              </div>
              <ComposerPrimitive.AddAttachment multiple aria-label="Attach files" className="zalava-button zalava-button--secondary composer-attach" onClick={() => setFileOptionsOpen(false)}>Attach files</ComposerPrimitive.AddAttachment>
        {uploadedFiles.length > 0 && <details className="uploaded-file-options">
          <summary>Uploaded files</summary>
          <p>Save a file to your private Knowledge library without uploading it again. This keeps a separate copy; removing a Chat attachment does not delete the Knowledge source.</p>
          <ul>{uploadedFiles.map((file) => <li key={file.attachmentId}>
            <span>{file.name}</span>
            {file.sourceId ? <a href={`/knowledge/${file.sourceId}`}>Open in Knowledge</a> : <button className="zalava-button zalava-button--secondary" type="button" disabled={pendingImports.includes(file.attachmentId)} onClick={() => saveUploadedFile(file.attachmentId)}>{pendingImports.includes(file.attachmentId) ? "Saving…" : "Save to knowledge"}</button>}
          </li>)}</ul>
          {!documentProcessing && <p>Reading saved sources needs an active document-processing module. Files can be stored now.</p>}
        </details>}


            </div>
          </div>
          {voiceStatus?.recognitionAvailable && (
            <button
              ref={pttButtonRef}
              className={`zalava-button composer-voice-toggle ${voiceState === "listening" ? "zalava-button--danger is-recording" : "zalava-button--secondary"}`}
              type="button"
              data-testid="voice-ptt-button"
              aria-pressed={voiceState === "listening"}
              aria-label={voiceState === "listening" ? "Stop recording and send" : undefined}
              title={
                voiceState === "listening"
                  ? "Stop recording and send"
                  : voiceState === "transcribing"
                    ? "Transcribing voice message"
                    : voiceState === "thinking" || voiceState === "processing"
                      ? "Waiting for reply"
                      : "Press to speak"
              }
              disabled={voiceState === "listening" ? false : !voiceReady}
              onClick={voiceState === "listening" ? stopPushToTalk : startPushToTalk}
            >
              <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><rect width="6" height="12" x="9" y="2" rx="3" /><path d="M5 10a7 7 0 0 0 14 0" /><line x1="12" x2="12" y1="17" y2="21" /><line x1="8" x2="16" y1="21" y2="21" /></svg>
              <span>
                {voiceState === "listening"
                  ? "Stop"
                  : voiceState === "transcribing"
                    ? "Transcribing…"
                    : voiceState === "thinking"
                      ? "Thinking…"
                      : voiceState === "processing"
                        ? "Sending…"
                        : voiceState === "preparing"
                          ? "Starting…"
                          : "Speak"}
              </span>
            </button>
          )}
          {voiceStatus?.synthesisAvailable && (
            <button
              className={`zalava-button zalava-button--secondary composer-voice-mute ${voiceMuted ? "is-muted" : ""}`}
              type="button"
              data-testid="voice-mute-button"
              aria-pressed={voiceMuted}
              aria-label="Mute audio"
              title={voiceMuted ? "Audio muted — click to unmute" : "Mute spoken replies"}
              onClick={toggleVoiceMute}
            >
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                <polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5" />
                {voiceMuted ? (
                  <>
                    <line x1="22" x2="16" y1="9" y2="15" />
                    <line x1="16" x2="22" y1="9" y2="15" />
                  </>
                ) : (
                  <path d="M15.54 8.46a5 5 0 0 1 0 7.07" />
                )}
              </svg>
              <span>Mute</span>
            </button>
          )}
          </div>
          <ComposerPrimitive.Send className="zalava-button composer-send">Send</ComposerPrimitive.Send>
        </div>
        {imports.length > 0 && (
          <ul className="attachment-list" aria-label="Imported sources">
            {imports.map((entry) => (
              <li key={entry.sourceId ?? entry.attachmentId}>
                Saved to Knowledge: <a href={`/knowledge/${entry.sourceId}`}>{entry.name}</a>. {documentProcessing ? "Processing pending; open the source for its result." : "A document-processing module is needed to read it."}
              </li>
            ))}
          </ul>
        )}
        {uploadError && <p role="alert">{uploadError}</p>}
      </fieldset>
      </ComposerPrimitive.Root>}
      </div>
      <aside id="chat-inspector" className="chat-inspector" aria-label="Workspace inspector">
        <button className="zalava-button zalava-button--secondary inspector-close" type="button" onClick={closeInspector}>Close details</button>
        <div role="tablist" aria-label="Workspace details">
          {["Details", "Run", "Context"].map((tab) => <button className="zalava-button zalava-button--secondary" type="button" key={tab} id={`inspector-tab-${tab}`} role="tab" tabIndex={inspectorTab === tab ? 0 : -1} aria-selected={inspectorTab === tab} onKeyDown={(event) => {
            const tabs = ["Details", "Run", "Context"];
            let next;
            if (event.key === "ArrowRight") next = tabs[(tabs.indexOf(tab) + 1) % tabs.length];
            else if (event.key === "ArrowLeft") next = tabs[(tabs.indexOf(tab) + tabs.length - 1) % tabs.length];
            else if (event.key === "Home") next = tabs[0];
            else if (event.key === "End") next = tabs.at(-1);
            if (next) { event.preventDefault(); setInspectorTab(next); document.getElementById(`inspector-tab-${next}`).focus(); }
          }} aria-controls="inspector-panel" onClick={() => setInspectorTab(tab)}>{tab}</button>)}
        </div>
        <div id="inspector-panel" role="tabpanel" aria-labelledby={`inspector-tab-${inspectorTab}`}>
          {inspectorTab === "Details" && (
            <MessageInspector
              assistantMessages={assistantMessages}
              selectedMessageId={selectedMessageId}
              onSelectMessage={(id) => { setSelectedMessageId(id); setExpandedToolId(null); }}
              expandedToolId={expandedToolId}
              onCollapseTool={() => setExpandedToolId(null)}
              evidenceError={evidenceError}
              onRetryEvidence={retryEvidence}
              onJumpToApproval={(requestId) => {
                if (window.matchMedia("(max-width: 1023px)").matches) setInspectorOpen(false);
                requestAnimationFrame(() => focusApprovalCard(requestId));
              }}
            />
          )}
          {inspectorTab === "Run" && <>
            {approvalPartitions.unassociated.length > 0 && <>
              <h2>Pending permissions</h2>
              {permissionFeedback && <p role="status">{permissionFeedback}</p>}
              {approvalPartitions.unassociated.map((approval) => <InlineApprovalCard key={approval.requestId} approval={approval} connected={status === "Connected"} onDecide={decideApproval} />)}
            </>}
            <h2>Recent work for your account</h2>
            <p>Tasks may belong to other conversations.</p>
            {Object.keys(jobs).length === 0 && <p>No recent tasks.</p>}
            {Object.entries(jobs).map(([jobId, job]) => <section className="execution" key={jobId} aria-label={`Execution ${jobId}`}>
              <strong>Execution {job.status.replace(/[_.]/g, " ")}</strong><p>{job.summary}</p><a href={`/jobs/${jobId}`}>View task evidence</a>
            </section>)}
          </>}
          {inspectorTab === "Context" && <>
            <section className="memory-review-notice" aria-label="Memory review">
              <h2>Memory proposals</h2><p>Only approved suggestions are saved for recall.</p>
              {memoryReviews.length === 0 && <p>No pending proposals.</p>}
              {memoryReviews.map(review => <section key={review.proposalId} className="memory-review-entry">
                <p>{review.summary}</p><div className="memory-review-actions">
                  <button className="zalava-button" type="button" disabled={Boolean(memoryDecision)} onClick={() => decideMemory(review.proposalId, 'approve')}>Approve memory</button>
                  <button className="zalava-button zalava-button--secondary" type="button" disabled={Boolean(memoryDecision)} onClick={() => decideMemory(review.proposalId, 'reject')}>Reject</button>
                  <a href={review.reviewUrl}>Full proposal</a>
                </div>{memoryDecision === review.proposalId && <p role="status">Saving decision…</p>}
              </section>)}
              {memoryFeedback && <p role="status">{memoryFeedback}</p>}
            </section>

            <h2>Available knowledge sources</h2><p>These sources are available to your account. This list does not show what the model used.</p>
            {imports.length === 0 ? <p>No sources imported in this session.</p> : <ul>{imports.map((entry) => <li key={entry.sourceId}><a href={`/knowledge/${entry.sourceId}`}>{entry.name}</a></li>)}</ul>}
            <p>Composer attachments apply to the next message. Knowledge imports remain available separately.</p>
          </>}
        </div>
      </aside>
      </div>
    </main>
  );
}

if (rootEl) {
  createRoot(rootEl).render(<ZalavaRuntime><Chat /></ZalavaRuntime>);
}
registerHtmxSurfaceLifecycle();
