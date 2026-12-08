package org.zalava.web.ui.protocol;

import java.util.List;

/**
 * Transport-neutral state sent by Zalava to a UI. Event data is observable state only; it never
 * grants a permission or authorizes a client-side action.
 */
public sealed interface UiEvent
    permits UiEvent.ConversationList,
        UiEvent.ConversationSnapshot,
        UiEvent.MemoryReviews,
        UiEvent.DocumentProcessingStatus,
        UiEvent.ChatDelta,
        UiEvent.ChatCompleted,
        UiEvent.ToolProgress,
        UiEvent.ToolResult,
        UiEvent.PermissionRequested,
        UiEvent.DirectPermissions,
        UiEvent.ArtifactAvailable,
        UiEvent.AttachmentAvailable,
        UiEvent.AttachmentRemoved,
        UiEvent.JobUpdated,
        UiEvent.Failure,
        UiEvent.Cancelled {

  String protocolVersion();

  record ConversationList(
      String protocolVersion, List<String> conversationIds, List<ConversationInfo> conversations)
      implements UiEvent {
    public ConversationList(String version, List<String> ids) {
      this(version, ids, List.of());
    }

    public ConversationList {
      conversationIds = List.copyOf(conversationIds);
      conversations = List.copyOf(conversations);
    }
  }

  record ConversationInfo(String id, String title, String createdAt, String updatedAt) {}

  record ConversationSnapshot(
      String protocolVersion,
      String conversationId,
      List<ConversationMessage> messages,
      String channelId,
      boolean canSend,
      boolean canContinue)
      implements UiEvent {
    public ConversationSnapshot {
      messages = List.copyOf(messages);
    }

    public ConversationSnapshot(String version, String id, List<ConversationMessage> messages) {
      this(version, id, messages, "web", true, false);
    }
  }

  record ConversationMessage(String role, String text, List<String> attachmentNames, String runId) {
    public ConversationMessage(String role, String text, List<String> names) {
      this(role, text, names, null);
    }

    public ConversationMessage(String role, String text) {
      this(role, text, List.of(), null);
    }

    public ConversationMessage {
      attachmentNames = List.copyOf(attachmentNames);
    }
  }

  record MemoryReviews(String protocolVersion, List<MemoryReview> reviews) implements UiEvent {
    public MemoryReviews {
      reviews = List.copyOf(reviews);
    }
  }

  record MemoryReview(String proposalId, String summary, String reviewUrl) {}

  record DocumentProcessingStatus(String protocolVersion, boolean available) implements UiEvent {}

  record ChatDelta(String protocolVersion, String conversationId, String text) implements UiEvent {}

  record ChatCompleted(
      String protocolVersion, String conversationId, String text, List<String> jobIds, String runId)
      implements UiEvent {
    public ChatCompleted(String version, String conversationId, String text, List<String> jobIds) {
      this(version, conversationId, text, jobIds, null);
    }

    public ChatCompleted {
      jobIds = List.copyOf(jobIds);
    }
  }

  record ToolProgress(String protocolVersion, String invocationId, String label, int percent)
      implements UiEvent {}

  record ToolResult(String protocolVersion, String invocationId, String summary)
      implements UiEvent {}

  record PermissionRequested(String protocolVersion, String jobId, String requestId, String summary)
      implements UiEvent {}

  record DirectPermissions(String protocolVersion, List<DirectPermission> requests, String feedback)
      implements UiEvent {
    public DirectPermissions {
      requests = List.copyOf(requests);
    }
  }

  record DirectPermission(
      String requestId,
      String summary,
      String arguments,
      String conversationId,
      String runId,
      String status,
      String actionLabel,
      String targetLabel,
      String impactLabel,
      String expiresAt,
      String outcomeMessage) {
    public DirectPermission(String requestId, String summary, String arguments) {
      this(requestId, summary, arguments, "", "", "pending", "", "", "", "", "");
    }
  }

  record ArtifactAvailable(String protocolVersion, String artifactId, String name)
      implements UiEvent {}

  /** A server-issued, owner-scoped attachment reference; never a client-supplied path or owner. */
  record AttachmentAvailable(
      String protocolVersion,
      String attachmentId,
      String sourceId,
      String intent,
      String name,
      String contentType,
      long byteCount,
      String sha256)
      implements UiEvent {}

  record AttachmentRemoved(String protocolVersion, String attachmentId) implements UiEvent {}

  record JobUpdated(String protocolVersion, String jobId, String status, String summary)
      implements UiEvent {}

  record Failure(String protocolVersion, String operation, String message, String runId)
      implements UiEvent {
    public Failure(String version, String operation, String message) {
      this(version, operation, message, null);
    }
  }

  record Cancelled(String protocolVersion, String operationId, String reason) implements UiEvent {}
}
