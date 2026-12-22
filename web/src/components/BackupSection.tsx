"use client";

import { useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { Archive, FileUp, FolderOpen, Loader2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import {
  applyBackup,
  listBackups,
  openBackupFolder,
  readBackup,
  saveBackupToDisk,
  type BackupFile,
} from "@/lib/backup";

function formatSize(bytes: number): string {
  return bytes < 1024 * 1024 ? `${Math.max(1, Math.round(bytes / 1024))} KB` : `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}

export function BackupSection() {
  const { t } = useTranslation();
  const [saving, setSaving] = useState(false);
  const [restoreOpen, setRestoreOpen] = useState(false);
  const [files, setFiles] = useState<BackupFile[] | null>(null);
  const [confirming, setConfirming] = useState<string | null>(null);
  const pickerRef = useRef<HTMLInputElement>(null);

  const create = async () => {
    setSaving(true);
    try {
      const saved = await saveBackupToDisk();
      if (!saved) return toast.error(t("settings.backupSaveError"));
      toast.success(t("settings.backupSaved"), {
        description: saved.file.path,
        action: { label: t("settings.backupOpenFolder"), onClick: openBackupFolder },
      });
    } catch {
      toast.error(t("settings.backupSaveError"));
    } finally {
      setSaving(false);
    }
  };

  const openRestore = () => {
    setFiles(null);
    setConfirming(null);
    setRestoreOpen(true);
    listBackups().then(setFiles).catch(() => setFiles([]));
  };

  // reload so every in-memory hook picks the restored data up from storage
  const restoreFrom = (text: string | null) => {
    if (!text || !applyBackup(text)) return toast.error(t("settings.backupInvalid"));
    toast.success(t("settings.backupRestored"));
    setTimeout(() => window.location.reload(), 600);
  };

  return (
    <section className="bg-card rounded-2xl p-5 md:p-8 mt-6 md:mt-8">
      <div className="flex items-center gap-3">
        <Archive className="w-9 h-9 md:w-11 md:h-11 text-primary flex-shrink-0" />
        <div>
          <p className="font-semibold text-lg md:text-xl text-foreground">{t("settings.backupTitle")}</p>
          <p className="text-sm md:text-base text-muted-foreground">{t("settings.backupDesc")}</p>
        </div>
      </div>

      <div className="flex flex-wrap gap-3 mt-6">
        <Button onClick={create} disabled={saving} size="lg" className="h-14 px-8 text-lg">
          {saving ? <Loader2 className="animate-spin" /> : t("settings.backupCreate")}
        </Button>
        <Button onClick={openRestore} variant="outline" size="lg" className="h-14 px-8 text-lg">
          {t("settings.backupRestore")}
        </Button>
        <Button onClick={openBackupFolder} variant="outline" size="lg" className="h-14 px-6 text-lg gap-2">
          <FolderOpen />
          {t("settings.backupOpenFolder")}
        </Button>
      </div>

      <Dialog open={restoreOpen} onOpenChange={setRestoreOpen}>
        <DialogContent className="max-w-lg p-8">
          <DialogHeader>
            <DialogTitle className="text-xl md:text-2xl">{t("settings.backupRestoreTitle")}</DialogTitle>
            <DialogDescription className="text-base">{t("settings.backupRestoreDesc")}</DialogDescription>
          </DialogHeader>

          <div className="max-h-72 overflow-y-auto space-y-2">
            {files === null ? (
              <div className="flex justify-center py-6">
                <Loader2 className="w-7 h-7 animate-spin text-primary" />
              </div>
            ) : files.length === 0 ? (
              <p className="text-muted-foreground py-4">{t("settings.backupNone")}</p>
            ) : (
              files.map((file) => (
                <div key={file.name} className="flex items-center justify-between gap-3 rounded-lg border border-border p-3">
                  <div className="min-w-0">
                    <p className="text-sm font-medium text-foreground">{new Date(file.modified).toLocaleString()}</p>
                    <p className="text-xs text-muted-foreground truncate">{formatSize(file.size)} · {file.name}</p>
                  </div>
                  {confirming === file.name ? (
                    <div className="flex gap-2 flex-shrink-0">
                      <Button size="sm" onClick={() => readBackup(file.name).then(restoreFrom)}>
                        {t("settings.backupConfirmYes")}
                      </Button>
                      <Button size="sm" variant="outline" onClick={() => setConfirming(null)}>
                        {t("settings.cancel")}
                      </Button>
                    </div>
                  ) : (
                    <Button size="sm" variant="outline" className="flex-shrink-0" onClick={() => setConfirming(file.name)}>
                      {t("settings.backupRestore")}
                    </Button>
                  )}
                </div>
              ))
            )}
          </div>

          <input
            ref={pickerRef}
            type="file"
            accept=".json,application/json"
            className="hidden"
            onChange={(e) => {
              const file = e.target.files?.[0];
              e.target.value = "";
              if (file) file.text().then(restoreFrom).catch(() => restoreFrom(null));
            }}
          />
          <Button variant="outline" className="h-12 gap-2 text-base" onClick={() => pickerRef.current?.click()}>
            <FileUp />
            {t("settings.backupPickFile")}
          </Button>
        </DialogContent>
      </Dialog>
    </section>
  );
}
