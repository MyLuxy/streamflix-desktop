import { Languages, Server, Check, Search, Loader2, ExternalLink, Download, RotateCw, AlertTriangle, Info, TerminalSquare, Pencil } from "lucide-react";
import { motion } from "framer-motion";
import { Button } from "@/components/ui/button";
import { useTranslation } from "react-i18next";
import { languages } from "@/i18n";
import { useEffect, useMemo, useState, useTransition } from "react";
import { usePathname, useRouter } from "next/navigation";
import { useLocale } from "@/hooks/useLocale";
import { useProviders, type StreamflixProvider } from "@/hooks/useStreamflix";
import {
  getSelectedProviderClient,
  setSelectedProviderClient,
  getSavedProviderLangFilter,
  setSavedProviderLangFilter,
} from "@/lib/provider";
import { proxyImage, PROVIDER_LOGO_FALLBACK, GENERIC_PROVIDER_LOGO } from "@/lib/constants";
import { LanguageFilterDropdown } from "@/components/LanguageFilterDropdown";
import { useDesktopUpdate } from "@/hooks/useDesktopUpdate";
import { useAppVersion } from "@/hooks/useAppVersion";
import { POPULAR_PROVIDERS_BY_LANGUAGE } from "@/lib/popular-providers";
import { isAnimeProvider } from "@/lib/anime-providers";
import { BACKEND_URL } from "@/lib/backend";
import { setCustomTmdbKeyClient } from "@/lib/tmdb-key";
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
import { openExternalLink } from "@/lib/open-external";
import { Switch } from "@/components/ui/switch";
import { DiscordIcon } from "@/components/icons/DiscordIcon";
import { isDiscordPresenceEnabled, setDiscordPresenceEnabled } from "@/lib/discord-presence";
import { useImagePreload } from "@/hooks/useImagePreload";
import { allLanguageFlagUrls } from "@/lib/content-languages";
import { Dialog, DialogContent, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { ProviderUrlDialog } from "@/components/ProviderUrlDialog";
import { HistorySection } from "@/components/HistorySection";
import { BackupSection } from "@/components/BackupSection";

const CREDITS_AVATAR_URL = "https://github.com/MyLuxy.png?size=192";

export function SettingsPage() {
  const { t } = useTranslation();
  const pathname = usePathname();
  const router = useRouter();
  const currentLocale = useLocale();
  const [debugOpen, setDebugOpen] = useState(false);
  const [editingProvider, setEditingProvider] = useState<string | null>(null);
  // real value read in the effect below, localStorage isnt there on the server render
  const [discordPresence, setDiscordPresence] = useState(true);
  useEffect(() => setDiscordPresence(isDiscordPresenceEnabled()), []);
  const { data: providers, isLoading: loadingProviders } = useProviders();
  const { isDesktop, state: updateState, download: downloadUpdate, restart: restartToInstall } = useDesktopUpdate();
  const appVersion = useAppVersion();
  const [selectedProvider, setSelectedProvider] = useState<string | null>(null);
  const [providerSearch, setProviderSearch] = useState("");
  // null on first render to avoid a hydration mismatch, real value applied in the effect below
  const [providerLangFilter, setProviderLangFilterState] = useState<string | null>(null);
  // buttons stay disabled while pending so switching fast doesnt queue up scrape requests
  const [isPending, startTransition] = useTransition();
  const [tmdbKeyInput, setTmdbKeyInput] = useState("");
  const [tmdbKeyError, setTmdbKeyError] = useState<string | null>(null);
  const [tmdbKeyStatus, setTmdbKeyStatus] = useState<"idle" | "checking" | "valid" | "invalid">("idle");
  // whether a key is saved server-side, the input never gets pre-filled with the actual secret
  const [hasStoredTmdbKey, setHasStoredTmdbKey] = useState(false);

  useEffect(() => {
    setSelectedProvider(getSelectedProviderClient());
    setProviderLangFilterState(getSavedProviderLangFilter());

    fetch(`${BACKEND_URL}/api/settings/tmdb-key`)
      .then((res) => res.json())
      .then((data) => {
        if (data.hasCustomKey) setHasStoredTmdbKey(true);
      })
      .catch(() => {});
  }, []);

  useEffect(() => {
    const key = tmdbKeyInput.trim();
    if (!key) {
      // typing then erasing shouldnt silently delete a saved key, removing it is its own action below
      setTmdbKeyStatus(hasStoredTmdbKey ? "valid" : "idle");
      setTmdbKeyError(null);
      return;
    }
    setTmdbKeyStatus("checking");
    setTmdbKeyError(null);
    const timer = setTimeout(async () => {
      try {
        const res = await fetch(`${BACKEND_URL}/api/settings/tmdb-key`, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ apiKey: key }),
        });
        const data = await res.json();
        if (!res.ok || !data.success) {
          setTmdbKeyStatus("invalid");
          setTmdbKeyError(t("setup.tmdb.invalidKey"));
          return;
        }
        setCustomTmdbKeyClient(key);
        setHasStoredTmdbKey(true);
        setTmdbKeyStatus("valid");
      } catch {
        setTmdbKeyStatus("invalid");
        setTmdbKeyError(t("setup.tmdb.networkError"));
      }
    }, 600);
    return () => clearTimeout(timer);
    // only the typed key should retrigger this, not every t() reference change
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [tmdbKeyInput, hasStoredTmdbKey]);

  const removeStoredTmdbKey = () => {
    setCustomTmdbKeyClient(null);
    setHasStoredTmdbKey(false);
    setTmdbKeyInput("");
    setTmdbKeyStatus("idle");
    fetch(`${BACKEND_URL}/api/settings/tmdb-key`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ apiKey: null }),
    }).catch(() => {});
  };

  const setProviderLangFilter = (code: string | null) => {
    setProviderLangFilterState(code);
    setSavedProviderLangFilter(code);
  };

  const changeProvider = (name: string) => {
    if (name === selectedProvider || isPending) return;
    setSelectedProviderClient(name);
    setSelectedProvider(name);
    startTransition(() => {
      router.refresh();
    });
  };

  const changeLanguage = (lng: string) => {
    if (lng === currentLocale) return;
    document.cookie = `NEXT_LOCALE=${lng};path=/;max-age=31536000;samesite=lax`;
    const parts = pathname.split("/");
    parts[1] = lng;
    window.location.assign(parts.join("/") || "/");
  };

  const availableProviderLanguages = useMemo(
    () => Array.from(new Set((providers ?? []).map((p) => p.language))).sort(),
    [providers]
  );

  const filteredProviders = useMemo(() => {
    const q = providerSearch.trim().toLowerCase();
    return (providers ?? []).filter((p) => {
      if (providerLangFilter && p.language !== providerLangFilter) return false;
      if (q && !p.name.toLowerCase().includes(q)) return false;
      return true;
    });
  }, [providers, providerSearch, providerLangFilter]);

  // also filtered by search, otherwise it looks like search only works on the "all" section
  const popularProviders = useMemo(() => {
    const names = POPULAR_PROVIDERS_BY_LANGUAGE[providerLangFilter ?? "all"];
    if (!names) return [];
    const q = providerSearch.trim().toLowerCase();
    return names
      .map((name) => providers?.find((p) => p.name === name))
      .filter((p): p is StreamflixProvider => !!p && (!q || p.name.toLowerCase().includes(q)));
  }, [providers, providerLangFilter, providerSearch]);

  const animeProviders = useMemo(() => {
    const q = providerSearch.trim().toLowerCase();
    return (providers ?? []).filter(
      (p) =>
        isAnimeProvider(p.name) &&
        (!providerLangFilter || p.language === providerLangFilter) &&
        (!q || p.name.toLowerCase().includes(q))
    );
  }, [providers, providerLangFilter, providerSearch]);

  // flags and provider logos load before the page shows, otherwise they pop in a beat late (the language dropdown's
  // flags only start loading once it opens)
  const preloadUrls = useMemo(
    () => [
      ...Object.values(languages).map((l) => l.flagUrl),
      ...allLanguageFlagUrls(),
      PROVIDER_LOGO_FALLBACK,
      GENERIC_PROVIDER_LOGO,
      CREDITS_AVATAR_URL,
      ...(providers ?? []).map((p) => proxyImage(p.logo)),
    ],
    [providers],
  );
  const imagesReady = useImagePreload(preloadUrls, !loadingProviders);
  // only show the spinner if it actually takes a moment, a warm cache resolves fast enough to never need it
  const [showLoader, setShowLoader] = useState(false);
  useEffect(() => {
    if (imagesReady) return;
    const timer = setTimeout(() => setShowLoader(true), 150);
    return () => clearTimeout(timer);
  }, [imagesReady]);

  return (
    <div className="max-w-6xl mx-auto px-1 md:px-0 -mt-6 md:mt-0">
      {!imagesReady && showLoader && (
        <div className="flex items-center justify-center min-h-[70vh]">
          <div className="page-loader">
            <span className="page-loader-bar" />
            <span className="page-loader-bar" />
            <span className="page-loader-bar" />
          </div>
        </div>
      )}
      <motion.div
        className={imagesReady ? undefined : "hidden"}
        initial={{ opacity: 0, y: 20 }}
        animate={imagesReady ? { opacity: 1, y: 0 } : { opacity: 0, y: 20 }}
      >
        <h1 className="text-3xl md:text-5xl font-bold text-foreground mb-8 md:mb-12">
          {t('settings.title')}
        </h1>

        {isDesktop && updateState.status !== "idle" && (
          <section
            className={`bg-card rounded-2xl p-5 md:p-8 mb-6 md:mb-8 border-2 ${
              updateState.status === "error" ? "border-destructive/40" : "border-primary/40"
            }`}
          >
            <div className="flex flex-col sm:flex-row sm:items-center gap-4 sm:gap-6">
              <div className="flex items-center gap-3 flex-1 min-w-0">
                {updateState.status === "error" ? (
                  <AlertTriangle className="w-6 h-6 md:w-7 md:h-7 text-destructive flex-shrink-0" />
                ) : (
                  <Download className="w-6 h-6 md:w-7 md:h-7 text-primary flex-shrink-0" />
                )}
                <div className="min-w-0">
                  <p className="font-semibold text-lg md:text-xl text-foreground">
                    {updateState.status === "downloaded"
                      ? t('settings.updateReadyTitle', { version: updateState.version })
                      : updateState.status === "error"
                      ? t('settings.updateErrorTitle')
                      : t('settings.updateAvailableTitle', { version: updateState.version })}
                  </p>
                  {updateState.status === "downloading" ? (
                    <div className="mt-2 h-1.5 w-full max-w-xs rounded-full bg-secondary overflow-hidden">
                      <div
                        className="h-full bg-primary transition-all"
                        style={{ width: `${Math.round(updateState.percent ?? 0)}%` }}
                      />
                    </div>
                  ) : (
                    <p className="text-sm md:text-base text-muted-foreground">
                      {updateState.status === "downloaded"
                        ? t('settings.updateReadyDesc')
                        : updateState.status === "error"
                        ? t('settings.updateErrorDesc')
                        : t('settings.updateAvailableDesc')}
                    </p>
                  )}
                </div>
              </div>
              {updateState.status === "available" && (
                <Button onClick={downloadUpdate} size="lg" className="gap-3 flex-shrink-0 h-14 px-8 text-xl [&_svg]:size-6">
                  <Download />
                  {t('settings.updateDownload')}
                </Button>
              )}
              {updateState.status === "downloading" && (
                <Button disabled size="lg" className="gap-3 flex-shrink-0 h-14 px-8 text-xl [&_svg]:size-6">
                  <Loader2 className="animate-spin" />
                  {Math.round(updateState.percent ?? 0)}%
                </Button>
              )}
              {updateState.status === "downloaded" && (
                <Button onClick={restartToInstall} size="lg" className="gap-3 flex-shrink-0 h-14 px-8 text-xl [&_svg]:size-6">
                  <RotateCw />
                  {t('settings.updateRestart')}
                </Button>
              )}
              {updateState.status === "error" && (
                <Button
                  onClick={downloadUpdate}
                  size="lg"
                  variant="destructive"
                  className="gap-3 flex-shrink-0 h-14 px-8 text-xl [&_svg]:size-6"
                >
                  <RotateCw />
                  {t('settings.updateRetry')}
                </Button>
              )}
            </div>
          </section>
        )}

        <section className="bg-card rounded-2xl p-5 md:p-8 mb-6 md:mb-8">
          <div className="flex items-center gap-3 mb-5 md:mb-6">
            <Languages className="w-6 h-6 md:w-7 md:h-7 text-primary flex-shrink-0" />
            <div>
              <p className="font-semibold text-lg md:text-xl text-foreground">{t('settings.language')}</p>
              <p className="text-sm md:text-base text-muted-foreground">
                {t('settings.languageDesc')}
              </p>
            </div>
          </div>
          <div className="grid grid-cols-2 md:grid-cols-4 gap-3 md:gap-4">
            {Object.entries(languages).map(([code, { nativeName, flagUrl }]) => (
              <Button
                key={code}
                variant={currentLocale === code ? "default" : "outline"}
                onClick={() => changeLanguage(code)}
                className="h-14 md:h-16 gap-2.5 text-base md:text-lg justify-start px-4 md:px-5"
              >
                <img src={flagUrl} alt={code} className="w-7 h-5 md:w-8 md:h-6 rounded-sm object-cover flex-shrink-0" />
                {nativeName}
              </Button>
            ))}
          </div>
        </section>

        <section className="bg-card rounded-2xl p-5 md:p-8 mb-6 md:mb-8">
          <div className="flex items-center gap-3 mb-5 md:mb-6">
            <img src={PROVIDER_LOGO_FALLBACK} alt="" className="w-12 h-12 md:w-16 md:h-16 rounded flex-shrink-0" />
            <div>
              <p className="font-semibold text-lg md:text-xl text-foreground">{t('setup.tmdb.title')}</p>
              <p className="text-sm md:text-base text-muted-foreground">
                {t('setup.tmdb.description')}
              </p>
            </div>
          </div>

          <div className="max-w-lg">
            <div className="flex items-center gap-2">
              <div className="relative flex-1">
                <input
                  type="password"
                  value={tmdbKeyInput}
                  onChange={(e) => setTmdbKeyInput(e.target.value)}
                  placeholder={hasStoredTmdbKey ? t('setup.tmdb.customActive') : t('setup.tmdb.placeholder')}
                  className={`w-full h-12 pl-4 pr-11 rounded-md border-2 bg-card text-foreground placeholder:text-muted-foreground text-sm outline-none transition-colors ${
                    tmdbKeyStatus === "invalid"
                      ? "border-red-400"
                      : "border-border focus:border-primary"
                  }`}
                />
                <div className="absolute right-3.5 top-1/2 -translate-y-1/2">
                  {tmdbKeyStatus === "checking" && <Loader2 className="w-4 h-4 text-muted-foreground animate-spin" />}
                  {tmdbKeyStatus === "valid" && <Check className="w-4 h-4 text-emerald-400" />}
                </div>
              </div>
              {hasStoredTmdbKey && !tmdbKeyInput && (
                <AlertDialog>
                  <AlertDialogTrigger asChild>
                    <button
                      className="h-12 px-4 flex-shrink-0 rounded-md border-2 border-border text-sm text-muted-foreground hover:border-red-400 hover:text-red-400 transition-colors"
                    >
                      {t('setup.tmdb.remove')}
                    </button>
                  </AlertDialogTrigger>
                  <AlertDialogContent className="max-w-sm rounded-2xl bg-card border-border p-6">
                    <AlertDialogHeader>
                      <AlertDialogTitle className="text-foreground">
                        {t('setup.tmdb.removeConfirmTitle')}
                      </AlertDialogTitle>
                      <AlertDialogDescription>
                        {t('setup.tmdb.removeConfirmDesc')}
                      </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                      <AlertDialogCancel>{t('content.cancel')}</AlertDialogCancel>
                      <AlertDialogAction
                        onClick={removeStoredTmdbKey}
                        className="bg-red-500 text-white hover:bg-red-500/90"
                      >
                        {t('setup.tmdb.remove')}
                      </AlertDialogAction>
                    </AlertDialogFooter>
                  </AlertDialogContent>
                </AlertDialog>
              )}
            </div>
            <a
              href="https://www.themoviedb.org/settings/api"
              target="_blank"
              rel="noreferrer"
              onClick={openExternalLink}
              className="inline-flex items-center gap-1.5 mt-2 text-sm text-muted-foreground hover:text-foreground transition-colors"
            >
              {t('setup.tmdb.getKeyLink')}
              <ExternalLink className="w-3.5 h-3.5" />
            </a>
            {tmdbKeyError && <p className="mt-2 text-sm text-red-400">{tmdbKeyError}</p>}
          </div>
        </section>

        <section className="bg-card rounded-2xl p-5 md:p-8 mb-6 md:mb-8">
          <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-4 mb-5 md:mb-6">
            <div className="flex items-center gap-3">
              <Server className="w-9 h-9 md:w-11 md:h-11 text-primary flex-shrink-0" />
              <div>
                <p className="font-semibold text-lg md:text-xl text-foreground">{t('settings.contentSource')}</p>
                <p className="text-sm md:text-base text-muted-foreground">
                  {t('settings.contentSourceDesc')}
                </p>
              </div>
            </div>

            <div className="flex items-center gap-2 flex-shrink-0">
              <div className="relative flex-1 lg:flex-initial">
                <Search className="w-4 h-4 text-muted-foreground absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
                <input
                  type="text"
                  value={providerSearch}
                  onChange={(e) => setProviderSearch(e.target.value)}
                  placeholder={t('settings.searchProvider')}
                  className="h-11 w-full lg:w-56 pl-9 pr-3 text-sm border-2 border-border bg-card text-foreground placeholder:text-muted-foreground focus:outline-none focus:border-primary transition-colors rounded-md"
                />
              </div>
              <LanguageFilterDropdown
                value={providerLangFilter}
                onChange={setProviderLangFilter}
                availableLanguages={availableProviderLanguages}
              />
            </div>
          </div>

          {loadingProviders ? (
            <p className="text-sm text-muted-foreground py-8 text-center">{t('settings.loadingProviders')}</p>
          ) : filteredProviders.length === 0 ? (
            <p className="text-sm text-muted-foreground py-8 text-center">{t('settings.noProvidersFound')}</p>
          ) : (
            <div className="relative">
              <div
                className={`space-y-6 md:space-y-8 transition-opacity ${isPending ? "opacity-50 pointer-events-none" : ""}`}
              >
                {popularProviders.length > 0 && (
                  <div>
                    <p className="text-xl md:text-2xl font-bold text-foreground mb-3">{t('settings.popularProviders')}</p>
                    <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3 md:gap-4">
                      {popularProviders.map((p) => (
                        <ProviderTile
                          key={p.name}
                          provider={p}
                          isSelected={selectedProvider === p.name}
                          disabled={isPending}
                          onClick={() => changeProvider(p.name)}
                          onEdit={() => setEditingProvider(p.name)}
                        />
                      ))}
                    </div>
                  </div>
                )}

                {animeProviders.length > 0 && (
                  <div>
                    <p className="text-xl md:text-2xl font-bold text-foreground mb-3">{t('settings.animeProviders')}</p>
                    <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3 md:gap-4">
                      {animeProviders.map((p) => (
                        <ProviderTile
                          key={p.name}
                          provider={p}
                          isSelected={selectedProvider === p.name}
                          disabled={isPending}
                          onClick={() => changeProvider(p.name)}
                          onEdit={() => setEditingProvider(p.name)}
                        />
                      ))}
                    </div>
                  </div>
                )}

                <div>
                  <p className="text-xl md:text-2xl font-bold text-foreground mb-3">{t('settings.allProviders')}</p>
                  <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3 md:gap-4">
                    {filteredProviders.map((p) => (
                      <ProviderTile
                        key={p.name}
                        provider={p}
                        isSelected={selectedProvider === p.name}
                        disabled={isPending}
                        onClick={() => changeProvider(p.name)}
                          onEdit={() => setEditingProvider(p.name)}
                      />
                    ))}
                  </div>
                </div>
              </div>
              {isPending && (
                <div className="absolute inset-0 flex items-center justify-center gap-2 text-sm font-medium text-foreground">
                  <Loader2 className="w-5 h-5 animate-spin" />
                  {t('settings.switchingProvider')}
                </div>
              )}
            </div>
          )}
        </section>

        <HistorySection />

        <BackupSection />

        {isDesktop && (
          <section className="bg-card rounded-2xl p-5 md:p-8 mt-6 md:mt-8">
            <div className="flex items-center justify-between gap-3">
              <div className="flex items-center gap-3">
                <DiscordIcon className="w-9 h-9 md:w-11 md:h-11 text-primary flex-shrink-0" />
                <div>
                  <p className="font-semibold text-lg md:text-xl text-foreground">{t('settings.discord')}</p>
                  <p className="text-sm md:text-base text-muted-foreground">{t('settings.discordDesc')}</p>
                </div>
              </div>
              <Switch
                checked={discordPresence}
                onCheckedChange={(on) => {
                  setDiscordPresence(on);
                  setDiscordPresenceEnabled(on);
                }}
                aria-label={t('settings.discord')}
                className="scale-125"
              />
            </div>
          </section>
        )}

        <section className="bg-card rounded-2xl p-5 md:p-8 mt-6 md:mt-8">
          <div className="flex items-center justify-between gap-3 flex-wrap">
            <div className="flex items-center gap-3">
              <TerminalSquare className="w-9 h-9 md:w-11 md:h-11 text-primary flex-shrink-0" />
              <div>
                <p className="font-semibold text-lg md:text-xl text-foreground">{t('settings.debug')}</p>
                <p className="text-sm md:text-base text-muted-foreground">{t('settings.debugDesc')}</p>
              </div>
            </div>
            <Button onClick={() => setDebugOpen(true)} variant="outline" size="lg" className="h-14 px-8 text-lg">
              {t('settings.open')}
            </Button>
          </div>
        </section>

        <ProviderUrlDialog provider={editingProvider} onClose={() => setEditingProvider(null)} />

        <Dialog open={debugOpen} onOpenChange={setDebugOpen}>
          <DialogContent className="max-w-3xl p-10 md:p-12 [&>button:last-child]:hidden">
            <DialogHeader className="sr-only">
              <DialogTitle>{t('settings.debug')}</DialogTitle>
            </DialogHeader>
            <div className="divide-y divide-border [&>div:first-child]:pt-0 [&>div:last-child]:pb-0">
              <div className="flex items-center justify-between gap-6 flex-wrap py-8">
                <div className="flex items-center gap-4">
                  <TerminalSquare className="w-10 h-10 text-primary flex-shrink-0" />
                  <div>
                    <p className="font-semibold text-xl md:text-2xl text-foreground">{t('settings.debugTerminal')}</p>
                    <p className="text-base md:text-lg text-muted-foreground">{t('settings.debugDesc')}</p>
                  </div>
                </div>
                <Button
                  onClick={() => {
                    if (window.streamflixDesktop) window.streamflixDesktop.openDebugTerminal(currentLocale);
                    else window.open(`/${currentLocale}/debug`, "_blank", "width=900,height=640");
                  }}
                  variant="outline"
                  size="lg"
                  className="h-14 px-8 text-lg"
                >
                  {t('settings.debugOpen')}
                </Button>
              </div>
              {isDesktop && appVersion && (
                <div className="flex items-center justify-between gap-6 py-8">
                  <div className="flex items-center gap-4">
                    <Info className="w-10 h-10 text-primary flex-shrink-0" />
                    <p className="font-semibold text-xl md:text-2xl text-foreground">{t('settings.version')}</p>
                  </div>
                  <div className="flex items-baseline gap-4">
                    <p className="text-xl md:text-2xl text-muted-foreground">v{appVersion}</p>
                    <span
                      className={`text-base md:text-lg font-medium ${
                        updateState.status === "idle" ? "text-muted-foreground" : "text-primary"
                      }`}
                    >
                      {updateState.status === "idle" ? t('settings.versionUpToDate') : t('settings.versionUpdateAvailable')}
                    </span>
                  </div>
                </div>
              )}
            </div>
          </DialogContent>
        </Dialog>

        <section className="relative overflow-hidden rounded-2xl border border-fuchsia-500/30 bg-[#12051f] p-5 md:p-8 mt-6 md:mt-8">
          <div
            aria-hidden="true"
            className="pointer-events-none absolute inset-0 scale-110 bg-cover bg-[position:center_58%] blur-[3px]"
            style={{ backgroundImage: "url(/credits-bg.webp)" }}
          />
          <div
            aria-hidden="true"
            className="pointer-events-none absolute inset-0 bg-gradient-to-r from-black/60 via-black/25 to-black/10"
          />
          <div
            aria-hidden="true"
            className="pointer-events-none absolute inset-0 rounded-2xl ring-1 ring-inset ring-white/10"
          />
          <div className="relative flex flex-col sm:flex-row sm:items-center gap-5 sm:gap-6">
            <a
              href="https://github.com/MyLuxy"
              target="_blank"
              rel="noreferrer"
              onClick={openExternalLink}
              aria-label="MyLuxy"
              className="group relative flex-shrink-0 self-start sm:self-auto"
            >
              <div className="relative overflow-hidden rounded-full">
                <img
                  src={CREDITS_AVATAR_URL}
                  alt="MyLuxy"
                  className="h-[4.5rem] w-[4.5rem] md:h-24 md:w-24 object-cover bg-muted"
                  onError={(e) => {
                    (e.target as HTMLImageElement).style.visibility = "hidden";
                  }}
                />
                <span className="absolute inset-0 bg-black/0 transition-colors duration-200 group-hover:bg-black/25" />
              </div>
            </a>

            <div className="min-w-0 flex-1">
              <p className="text-xs md:text-sm font-medium uppercase tracking-[0.18em] text-fuchsia-200/70">
                {t('settings.credits')}
              </p>
              <a
                href="https://github.com/MyLuxy"
                target="_blank"
                rel="noreferrer"
                onClick={openExternalLink}
                className="mt-1 inline-block font-semibold text-2xl md:text-3xl text-white transition-colors hover:text-fuchsia-200"
              >
                MyLuxy
              </a>
            </div>

            <a
              href="https://github.com/MyLuxy"
              target="_blank"
              rel="noreferrer"
              onClick={openExternalLink}
              className="inline-flex h-14 items-center justify-center gap-3 self-start sm:self-auto rounded-md border border-white/30 bg-white/10 px-8 text-lg font-medium text-white shadow-[0_4px_14px_rgba(0,0,0,0.28),inset_0_1px_0_rgba(255,255,255,0.22)] backdrop-blur-md transition-all hover:bg-white/15 [&_svg]:size-6"
            >
              {t('settings.creditsLink')}
              <ExternalLink />
            </a>
          </div>
        </section>
      </motion.div>
    </div>
  );
}

function ProviderTile({
  provider,
  isSelected,
  disabled,
  onClick,
  onEdit,
}: {
  provider: StreamflixProvider;
  isSelected: boolean;
  disabled: boolean;
  onClick: () => void;
  onEdit: () => void;
}) {
  const { t } = useTranslation();
  return (
    <div className="group relative">
      <button
        onClick={onClick}
        disabled={disabled}
        className={`flex w-full flex-col items-center gap-2.5 rounded-xl border-2 px-3 py-4 text-center transition-colors ${
          isSelected
            ? "border-primary bg-primary/10"
            : "border-border hover:border-primary/50 hover:bg-secondary/60"
        }`}
      >
        <div className="relative">
          <img
            src={proxyImage(provider.logo)}
            alt=""
            className="w-12 h-12 md:w-14 md:h-14 rounded-lg object-cover bg-muted"
            onError={(e) => {
              const img = e.target as HTMLImageElement;
              if (img.src.endsWith(GENERIC_PROVIDER_LOGO)) return;
              img.src = GENERIC_PROVIDER_LOGO;
            }}
          />
          {isSelected && (
            <span className="absolute -top-1.5 -right-1.5 w-5 h-5 rounded-full bg-primary flex items-center justify-center">
              <Check className="w-3.5 h-3.5 text-primary-foreground" />
            </span>
          )}
        </div>
        <span className="text-sm font-medium text-foreground truncate w-full">{provider.name}</span>
      </button>
      <button
        type="button"
        onClick={onEdit}
        aria-label={t('settings.providerUrlEdit')}
        title={t('settings.providerUrlEdit')}
        className={`absolute top-2 right-2 w-11 h-11 rounded-full flex items-center justify-center border-2 shadow-md transition-all opacity-0 group-hover:opacity-100 focus-visible:opacity-100 [@media(hover:none)]:opacity-100 ${
          provider.customHost
            ? "bg-primary text-primary-foreground border-primary"
            : "bg-background text-foreground border-border hover:border-primary hover:text-primary"
        }`}
      >
        <Pencil className="w-5 h-5" />
      </button>
    </div>
  );
}
