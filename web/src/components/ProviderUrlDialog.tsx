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

  useEffect(() => {
    if (!provider) return;
    setInfo(null);
    fetch(`${BACKEND_URL}/api/settings/provider-url?provider=${encodeURIComponent(provider)}`)
      .then((res) => res.json())
      .then((data: ProviderUrlInfo) => {
        setInfo(data);
        setValue(data.customHost ?? data.effectiveHost);
      })
      .catch(() => toast.error(t("settings.providerUrlError")));
  }, [provider, t]);

  const send = async (body: { url?: string; reset?: boolean }) => {
    if (!provider) return;
    setBusy(true);
    try {
      const res = await fetch(`${BACKEND_URL}/api/settings/provider-url`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ provider, ...body }),
      });
      const data = await res.json();
      if (!data.success) {
        toast.error(t(data.error === "invalid address" ? "settings.providerUrlInvalid" : "settings.providerUrlError"));
        return;
      }
      if (body.reset) toast.success(t("settings.providerUrlResetDone"));
      else toast[data.reachable ? "success" : "warning"](t(data.reachable ? "settings.providerUrlSaved" : "settings.providerUrlUnreachable"));
      queryClient.invalidateQueries({ queryKey: ["streamflix", "providers"] });
      onClose();
    } catch {
      toast.error(t("settings.providerUrlError"));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open={!!provider} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="max-w-lg p-8">
        <DialogHeader>
          <DialogTitle className="text-xl md:text-2xl">{t("settings.providerUrlTitle", { name: provider })}</DialogTitle>
          <DialogDescription className="text-base">{t("settings.providerUrlDesc")}</DialogDescription>
        </DialogHeader>

        {!info ? (
          <div className="flex justify-center py-8">
            <Loader2 className="w-8 h-8 animate-spin text-primary" />
          </div>
        ) : !info.editable ? (
          <p className="text-muted-foreground py-4">{t("settings.providerUrlNotEditable")}</p>
        ) : (
          <div className="space-y-4">
            <Input
              value={value}
              onChange={(e) => setValue(e.target.value)}
              onKeyDown={(e) => e.key === "Enter" && value.trim() && !busy && send({ url: value })}
              placeholder="example.com"
              spellCheck={false}
              autoFocus
              className="h-12 text-base"
            />
            <div className="text-sm text-muted-foreground space-y-0.5">
              <p>{t("settings.providerUrlOriginal")}: <span className="text-foreground">{info.defaultHost}</span></p>
              {info.remoteHost && (
                <p>{t("settings.providerUrlRemote")}: <span className="text-foreground">{info.remoteHost}</span></p>
              )}
            </div>
            <div className="flex gap-3 pt-2">
              <Button onClick={() => send({ url: value })} disabled={busy || !value.trim()} className="h-12 flex-1 text-base">
                {busy ? <Loader2 className="animate-spin" /> : t("settings.providerUrlSave")}
              </Button>
              {info.customHost && (
                <Button onClick={() => send({ reset: true })} disabled={busy} variant="outline" className="h-12 flex-1 text-base">
                  {t("settings.providerUrlReset")}
                </Button>
              )}
            </div>
          </div>
        )}
      </DialogContent>
    </Dialog>
  );
}
