"use client";

import { useEffect } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { AlertTriangle, ArrowLeft, Home, RotateCcw } from "lucide-react";
import { useTranslation } from "react-i18next";
import { Navigation } from "@/components/Navigation";
import { Button } from "@/components/ui/button";
import { useLocale } from "@/hooks/useLocale";
import { localePath } from "@/lib/links";

export default function LocaleError({
  error,
  reset,
}: {
  error: Error & { digest?: string };
  reset: () => void;
}) {
  const { t } = useTranslation();
  const router = useRouter();
  const locale = useLocale();

  useEffect(() => {
    console.error("[StreamFlix] page crashed:", error);
  }, [error]);

  const goBack = () => {
    // a direct hit on the broken route has nothing behind it, home is the only way out then
    if (window.history.length > 1) router.back();
    else router.replace(localePath(locale, "/"));
  };

  return (
    <div className="min-h-screen bg-background">
      <Navigation />

      <main className="flex min-h-screen items-center justify-center px-4 pt-24 pb-24">
        <div className="flex max-w-md flex-col items-center gap-6 text-center">
          <div className="flex h-20 w-20 items-center justify-center rounded-full bg-secondary ring-1 ring-border">
            <AlertTriangle className="h-9 w-9 text-destructive" />
          </div>

          <div className="space-y-2">
            <h1 className="text-2xl font-semibold text-foreground">{t("error.title")}</h1>
            <p className="text-muted-foreground">{t("error.description")}</p>
          </div>

          <div className="flex flex-wrap items-center justify-center gap-3">
            <Button size="lg" className="gap-2" onClick={goBack}>
              <ArrowLeft className="h-5 w-5" />
              {t("error.back")}
            </Button>
            <Button asChild size="lg" variant="secondary" className="gap-2">
              <Link href={localePath(locale, "/")}>
                <Home className="h-5 w-5" />
                {t("error.home")}
              </Link>
            </Button>
            <Button size="lg" variant="outline" className="gap-2" onClick={reset}>
              <RotateCcw className="h-5 w-5" />
              {t("error.retry")}
            </Button>
          </div>
        </div>
      </main>
    </div>
  );
}
