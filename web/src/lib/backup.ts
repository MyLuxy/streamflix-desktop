import { BACKEND_URL } from "@/lib/backend";

// everything the app keeps in the browser that is worth carrying over, downloads are left out since the files live on disk
const BACKUP_KEYS = [
  "streamflix_continue_watching",
  "streamflix_episode_progress",
  "streamflix_history_enabled",
  "streamify-watchlist",
  "streamify-custom-links",
  "streamify-global-sources",
  "streamify-subtitle-preferences",
];

const APP_ID = "streamflix-desktop";

export interface BackupFile {
  name: string;
  path: string;
  size: number;
  modified: number;
}

export function buildBackup(): string {
  const data: Record<string, string> = {};
  for (const key of BACKUP_KEYS) {
    const value = localStorage.getItem(key);
    if (value !== null) data[key] = value;
  }
  return JSON.stringify({ app: APP_ID, version: 1, exportedAt: new Date().toISOString(), data }, null, 2);
}

// replaces the saved data with the backup's, a key missing from the file means it was empty back then
export function applyBackup(text: string): boolean {
  let parsed: { app?: string; data?: Record<string, unknown> };
  try {
    parsed = JSON.parse(text);
  } catch {
    return false;
  }
  if (parsed?.app !== APP_ID || !parsed.data || typeof parsed.data !== "object") return false;
  for (const key of BACKUP_KEYS) {
    const value = parsed.data[key];
    if (typeof value === "string") localStorage.setItem(key, value);
    else localStorage.removeItem(key);
  }
  return true;
}

export async function saveBackupToDisk(): Promise<{ file: BackupFile; dir: string } | null> {
  const res = await fetch(`${BACKEND_URL}/api/backup/save`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ content: buildBackup() }),
  });
  const data = await res.json();
  return data.success ? { file: data.file, dir: data.dir } : null;
}

export async function listBackups(): Promise<BackupFile[]> {
  const res = await fetch(`${BACKEND_URL}/api/backup/list`);
  return res.ok ? res.json() : [];
}

export async function readBackup(name: string): Promise<string | null> {
  const res = await fetch(`${BACKEND_URL}/api/backup/read?name=${encodeURIComponent(name)}`);
  return res.ok ? res.text() : null;
}

export function openBackupFolder() {
  fetch(`${BACKEND_URL}/api/backup/open-folder`, { method: "POST" }).catch(() => {});
}
