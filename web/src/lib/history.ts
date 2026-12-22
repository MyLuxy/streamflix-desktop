const ENABLED_KEY = "streamflix_history_enabled";
const HISTORY_KEYS = ["streamflix_continue_watching", "streamflix_episode_progress"];

export function isHistoryEnabled(): boolean {
  if (typeof window === "undefined") return true;
  return localStorage.getItem(ENABLED_KEY) !== "false";
}

export function setHistoryEnabled(on: boolean) {
  localStorage.setItem(ENABLED_KEY, on ? "true" : "false");
  window.dispatchEvent(new Event("continueWatchingUpdated"));
}

export function clearHistory() {
  HISTORY_KEYS.forEach((key) => localStorage.removeItem(key));
  window.dispatchEvent(new Event("continueWatchingUpdated"));
}
