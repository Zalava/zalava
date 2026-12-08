import React, { useEffect, useRef, useState } from "react";
import { pendingApprovalsByConversation } from "./conversation-sidebar.js";

const NARROW_QUERY = "(max-width: 1024px)";

export function ConversationSidebar({
  open,
  conversationIds,
  conversationSummaries,
  activeConversationId,
  approvals,
  disabled,
  loading,
  formatDate,
  onSelect,
  onClose,
}) {
  const asideRef = useRef(null);
  const closeRef = useRef(null);
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;
  const wasOpenRef = useRef(false);
  const [isNarrow, setIsNarrow] = useState(
    () => typeof window !== "undefined" && window.matchMedia(NARROW_QUERY).matches,
  );
  const pendingCounts = pendingApprovalsByConversation(approvals);

  useEffect(() => {
    const mq = window.matchMedia(NARROW_QUERY);
    const update = (event) => setIsNarrow(event.matches);
    mq.addEventListener?.("change", update);
    return () => mq.removeEventListener?.("change", update);
  }, []);

  useEffect(() => {
    const openedNow = open && !wasOpenRef.current;
    wasOpenRef.current = open;
    if (!open || !isNarrow) return;
    if (openedNow) {
      closeRef.current?.focus({ preventScroll: true });
    }
    const onKeyDown = (event) => {
      if (event.key === "Escape") {
        event.preventDefault();
        onCloseRef.current();
        return;
      }
      if (event.key === "Tab" && asideRef.current) {
        const focusables = Array.from(
          asideRef.current.querySelectorAll(
            'button:not(:disabled), [href], input:not(:disabled), [tabindex]:not([tabindex="-1"])',
          ),
        ).filter((el) => el.offsetParent !== null);
        if (focusables.length === 0) return;
        const first = focusables[0];
        const last = focusables[focusables.length - 1];
        if (event.shiftKey && document.activeElement === first) {
          event.preventDefault();
          last.focus();
        } else if (!event.shiftKey && document.activeElement === last) {
          event.preventDefault();
          first.focus();
        }
      }
    };
    document.addEventListener("keydown", onKeyDown);
    return () => document.removeEventListener("keydown", onKeyDown);
  }, [open, isNarrow]);

  const handleOptionKeyDown = (event, index) => {
    const options = Array.from(
      asideRef.current?.querySelectorAll('[role="option"]:not(:disabled)') ?? [],
    );
    if (options.length === 0) return;
    let targetIndex = -1;
    if (event.key === "ArrowDown") targetIndex = (index + 1) % options.length;
    else if (event.key === "ArrowUp") targetIndex = (index - 1 + options.length) % options.length;
    else if (event.key === "Home") targetIndex = 0;
    else if (event.key === "End") targetIndex = options.length - 1;
    if (targetIndex >= 0) {
      event.preventDefault();
      options[targetIndex]?.focus();
    }
  };

  const activeIndex = Math.max(0, conversationIds.indexOf(activeConversationId));

  return (
    <>
      <div
        className={`chat-sidebar-backdrop ${open ? "is-active" : ""}`}
        aria-hidden="true"
        onClick={onClose}
      />
      <aside
        ref={asideRef}
        id="chat-conversations"
        className={`chat-sidebar ${open ? "is-open" : ""}`}
        role={isNarrow && open ? "dialog" : undefined}
        aria-modal={isNarrow && open ? "true" : undefined}
        aria-labelledby="chat-sidebar-heading"
      >
        <div className="chat-sidebar-header">
          <h2 id="chat-sidebar-heading" className="chat-sidebar-title">
            Conversations
          </h2>
          <button
            ref={closeRef}
            className="zalava-button zalava-button--secondary chat-sidebar-close"
            type="button"
            onClick={onClose}
          >
            Close
          </button>
        </div>

        <div className="conversations-scroll">
          {loading && conversationIds.length === 0 ? (
            <p className="chat-sidebar-empty">Loading…</p>
          ) : conversationIds.length === 0 ? (
            <p className="chat-sidebar-empty">No conversations yet.</p>
          ) : (
            <div
              className="conversation-list"
              role="listbox"
              aria-labelledby="chat-sidebar-heading"
            >
              {conversationIds.map((id, index) => {
                const summary = conversationSummaries.find((entry) => entry.id === id);
                const title = summary?.title ?? "Saved conversation";
                const timestamp = formatDate(summary?.updatedAt ?? summary?.createdAt);
                const isActive = id === activeConversationId;
                const pendingCount = pendingCounts.get(id) ?? 0;
                return (
                  <button
                    key={id}
                    type="button"
                    role="option"
                    className={`conversation-item ${isActive ? "is-active" : ""}`}
                    data-conversation-id={id}
                    aria-selected={isActive}
                    tabIndex={index === activeIndex ? 0 : -1}
                    disabled={disabled}
                    title={`${title} · ${timestamp}`}
                    onKeyDown={(event) => handleOptionKeyDown(event, index)}
                    onClick={() => onSelect(id)}
                  >
                    <span className="conversation-item-row">
                      <span className="conversation-item-title">{title}</span>
                      {pendingCount > 0 && (
                        <>
                          <span className="conversation-item-badge" aria-hidden="true">
                            {pendingCount}
                          </span>
                          <span className="sr-only">
                            {pendingCount} pending approval{pendingCount === 1 ? "" : "s"}
                          </span>
                        </>
                      )}
                    </span>
                    <span className="conversation-item-meta">{timestamp}</span>
                  </button>
                );
              })}
            </div>
          )}
        </div>
      </aside>
    </>
  );
}
