"use client";

import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { Loader2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { BACKEND_URL } from "@/lib/backend";

interface ProviderUrlInfo {
  defaultHost: string;
  remoteHost?: string | null;
  customHost?: string | null;
  effectiveHost: string;
  editable: boolean;
}

export function ProviderUrlDialog({ provider, onClose }: { provider: string | null; onClose: () => void }) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [info, setInfo] = useState<ProviderUrlInfo | null>(null);
  const [value, setValue] = useState("");
  const [busy, setBusy] = useState(false);
  const [unreachable, setUnreachable] = useState(false);

  useEffect(() => {
    if (!provider) return;
    setInfo(null);
    setUnreachable(false);
    fetch(`${BACKEND_URL}/api/settings/provider-url?provider=${encodeURIComponent(provider)}`)
      .then((res) => res.json())
      .then((data: ProviderUrlInfo) => {
        setInfo(data);
        setValue(data.customHost ?? data.effectiveHost);
      })
      .catch(() => toast.error(t("settings.providerUrlError")));
  }, [provider, t]);

  const send = async (body: { url?: string; reset?: boolean; force?: boolean }) => {
    if (!provider) return;
    setBusy(true);
    try {
      const res = await fetch(`${BACKEND_URL}/api/settings/provider-url`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ provider, ...body }),
      });
      const data = await res.json();
      if (!data.success && data.error === "unreachable") {
        setUnreachable(true);
        return;
      }
      if (!data.success) {
        toast.error(t(data.error === "invalid address" ? "settings.providerUrlInvalid" : "settings.providerUrlError"));
        return;
      }
      if (body.reset) toast.success(t("settings.providerUrlResetDone"));
      else toast[data.reachable ? "success" : "warning"](t(data.reachable ? "settings.providerUrlSaved" : "settings.providerUrlUnreachable"));
      queryClient.invalidateQueries({ queryKey: ["streamflix", "providers"] });
      await fetch("/api/revalidate", { method: "POST" }).catch(() => {});
      onClose();
    } catch {
      toast.error(t("settings.providerUrlError"));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open={!!provider} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="max-w-2xl p-10 md:p-12 [&>button:last-child]:right-5 [&>button:last-child]:top-5 [&>button:last-child]:rounded-full [&>button:last-child]:p-2.5 [&>button:last-child]:opacity-80 hover:[&>button:last-child]:bg-secondary [&>button:last-child_svg]:h-7 [&>button:last-child_svg]:w-7 focus:[&>button:last-child]:ring-0 focus:[&>button:last-child]:ring-offset-0 focus:[&>button:last-child]:outline-none" onOpenAutoFocus={(e) => e.preventDefault()}>
        <DialogHeader>
          <DialogTitle className="text-2xl md:text-3xl pr-10">{t("settings.providerUrlTitle", { name: provider })}</DialogTitle>
          <DialogDescription className="text-base md:text-lg">{t("settings.providerUrlDesc")}</DialogDescription>
        </DialogHeader>

        {!info ? (
          <div className="flex justify-center py-8">
            <Loader2 className="w-8 h-8 animate-spin text-primary" />
          </div>
        ) : !info.editable ? (
          <p className="text-lg text-muted-foreground py-4">{t("settings.providerUrlNotEditable")}</p>
        ) : (
          <div className="space-y-6 pt-2">
            <Input
              value={value}
              onChange={(e) => {
                setValue(e.target.value);
                setUnreachable(false);
              }}
              onKeyDown={(e) => e.key === "Enter" && value.trim() && !busy && !unreachable && send({ url: value })}
              placeholder="example.com"
              spellCheck={false}
              className="h-14 text-lg px-4"
            />
            <div className="text-base text-muted-foreground space-y-1">
              <p>{t("settings.providerUrlOriginal")}: <span className="text-foreground">{info.defaultHost}</span></p>
              {info.remoteHost && (
                <p>{t("settings.providerUrlRemote")}: <span className="text-foreground">{info.remoteHost}</span></p>
              )}
            </div>
            {unreachable ? (
              <div className="space-y-4 pt-2">
                <p className="text-lg text-foreground">{t("settings.providerUrlConfirm")}</p>
                <div className="flex gap-4">
                  <Button onClick={() => send({ url: value, force: true })} disabled={busy} className="h-14 flex-1 text-lg">
                    {busy ? <Loader2 className="animate-spin" /> : t("settings.providerUrlSaveAnyway")}
                  </Button>
                  <Button onClick={() => setUnreachable(false)} disabled={busy} variant="outline" className="h-14 flex-1 text-lg">
                    {t("settings.cancel")}
                  </Button>
                </div>
              </div>
            ) : (
              <div className="flex gap-4 pt-2">
                <Button onClick={() => send({ url: value })} disabled={busy || !value.trim()} className="h-14 flex-1 text-lg">
                  {busy ? <Loader2 className="animate-spin" /> : t("settings.providerUrlSave")}
                </Button>
                {info.customHost && (
                  <Button onClick={() => send({ reset: true })} disabled={busy} variant="outline" className="h-14 flex-1 text-lg">
                    {t("settings.providerUrlReset")}
                  </Button>
                )}
              </div>
            )}
          </div>
        )}
      </DialogContent>
    </Dialog>
  );
}
