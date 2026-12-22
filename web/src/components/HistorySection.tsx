"use client";

import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { History } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Switch } from "@/components/ui/switch";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { clearHistory, isHistoryEnabled, setHistoryEnabled } from "@/lib/history";

export function HistorySection() {
  const { t } = useTranslation();
  // real value read in the effect, localStorage isnt there on the server render
  const [enabled, setEnabled] = useState(true);
  useEffect(() => setEnabled(isHistoryEnabled()), []);

  return (
    <section className="bg-card rounded-2xl p-5 md:p-8 mt-6 md:mt-8">
      <div className="flex items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <History className="w-9 h-9 md:w-11 md:h-11 text-primary flex-shrink-0" />
          <div>
            <p className="font-semibold text-lg md:text-xl text-foreground">{t("settings.historyTitle")}</p>
            <p className="text-sm md:text-base text-muted-foreground">{t("settings.historyDesc")}</p>
          </div>
        </div>
        <Switch
          checked={enabled}
          onCheckedChange={(on) => {
            setEnabled(on);
            setHistoryEnabled(on);
          }}
          aria-label={t("settings.historyTitle")}
          className="scale-125"
        />
      </div>

      <div className="flex items-center justify-between gap-3 flex-wrap mt-6 pt-6 border-t border-border">
        <p className="text-sm md:text-base text-muted-foreground">{t("settings.historyClearDesc")}</p>
        <AlertDialog>
          <AlertDialogTrigger asChild>
            <Button variant="outline" size="lg" className="h-14 px-8 text-lg">
              {t("settings.historyClear")}
            </Button>
          </AlertDialogTrigger>
          <AlertDialogContent>
            <AlertDialogHeader>
              <AlertDialogTitle>{t("settings.historyClearConfirmTitle")}</AlertDialogTitle>
              <AlertDialogDescription>{t("settings.historyClearConfirmDesc")}</AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel>{t("settings.cancel")}</AlertDialogCancel>
              <AlertDialogAction
                onClick={() => {
                  clearHistory();
                  toast.success(t("settings.historyCleared"));
                }}
              >
                {t("settings.historyClear")}
              </AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
      </div>
    </section>
  );
}
