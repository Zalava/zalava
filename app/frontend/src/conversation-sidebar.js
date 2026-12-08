export const CONVERSATION_SIDEBAR_STORAGE_KEY = "zalava.chat.sidebarOpen";

export function readSidebarPreference(storage, desktopDefault = true) {
  try {
    const saved = storage?.getItem(CONVERSATION_SIDEBAR_STORAGE_KEY);
    if (saved === "true") return true;
    if (saved === "false") return false;
  } catch {
    /* Storage is optional. */
  }
  return desktopDefault;
}

export function writeSidebarPreference(storage, open) {
  try {
    storage?.setItem(CONVERSATION_SIDEBAR_STORAGE_KEY, open ? "true" : "false");
  } catch {
    /* Storage is optional. */
  }
}

export function pendingApprovalsByConversation(approvals) {
  const counts = new Map();
  for (const item of approvals ?? []) {
    if (!item?.conversationId) continue;
    const state = String(item.status ?? "PENDING").toUpperCase();
    if (state !== "PENDING") continue;
    counts.set(item.conversationId, (counts.get(item.conversationId) ?? 0) + 1);
  }
  return counts;
}
