"use client";

import { useEffect, useState } from "react";

const locales = ["en", "it", "fr", "es", "de", "ru"] as const;
type Locale = (typeof locales)[number];

// kept inline on purpose, this page has to render even when the app providers themselves are broken
const labels: Record<Locale, { title: string; description: string; back: string; home: string; retry: string }> = {
  en: {
    title: "Something went wrong",
    description: "The app couldn't load. Go back, or head to the home page.",
    back: "Go back",
    home: "Home",
    retry: "Try again",
  },
  it: {
    title: "Qualcosa è andato storto",
    description: "L'app non è riuscita a caricarsi. Torna indietro o vai alla home.",
    back: "Torna indietro",
    home: "Home",
    retry: "Riprova",
  },
  fr: {
    title: "Une erreur est survenue",
    description: "L'application n'a pas pu se charger. Revenez en arrière ou allez à l'accueil.",
    back: "Retour",
    home: "Accueil",
    retry: "Réessayer",
  },
  es: {
    title: "Algo salió mal",
    description: "La app no se pudo cargar. Vuelve atrás o ve al inicio.",
    back: "Volver",
    home: "Inicio",
    retry: "Reintentar",
  },
  de: {
    title: "Etwas ist schiefgelaufen",
    description: "Die App konnte nicht geladen werden. Geh zurück oder zur Startseite.",
    back: "Zurück",
    home: "Start",
    retry: "Erneut versuchen",
  },
  ru: {
    title: "Что-то пошло не так",
    description: "Не удалось загрузить приложение. Вернитесь назад или на главную.",
    back: "Назад",
    home: "Главная",
    retry: "Повторить",
  },
};

function pathLocale(): Locale {
  const seg = window.location.pathname.split("/")[1];
  return (locales as readonly string[]).includes(seg) ? (seg as Locale) : "en";
}

const buttonStyle = {
  display: "inline-flex",
  alignItems: "center",
  justifyContent: "center",
  gap: 8,
  padding: "12px 22px",
  borderRadius: 12,
  fontSize: 16,
  fontWeight: 500,
  cursor: "pointer",
  textDecoration: "none",
  border: "1px solid hsl(0 0% 18%)",
} as const;

export default function GlobalError({
  error,
  reset,
}: {
  error: Error & { digest?: string };
  reset: () => void;
}) {
  const [locale, setLocale] = useState<Locale>("en");

  useEffect(() => {
    setLocale(pathLocale());
    console.error("[StreamFlix] app crashed:", error);
  }, [error]);

  const text = labels[locale];
  const home = `/${locale}`;

  const goBack = () => {
    if (window.history.length > 1) window.history.back();
    else window.location.href = home;
  };

  return (
    <html lang={locale}>
      <body
        style={{
          margin: 0,
          minHeight: "100vh",
          background: "hsl(0 0% 4%)",
          color: "hsl(0 0% 98%)",
          fontFamily:
            "ui-sans-serif, system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif",
        }}
      >
        <header
          style={{
            display: "flex",
            alignItems: "center",
            justifyContent: "space-between",
            gap: 16,
            padding: "8px 24px",
            borderBottom: "1px solid hsl(0 0% 18%)",
            background: "hsl(0 0% 4% / 0.95)",
          }}
        >
          <a href={home} style={{ display: "flex", alignItems: "center" }}>
            <img src="/logo.png" alt="StreamFlix" style={{ height: 52, width: "auto" }} />
          </a>
          <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
            <button
              type="button"
              onClick={goBack}
              style={{ ...buttonStyle, background: "hsl(0 0% 100%)", color: "hsl(0 0% 0%)", borderColor: "transparent" }}
            >
              {text.back}
            </button>
            <a
              href={home}
              style={{ ...buttonStyle, background: "hsl(0 0% 12%)", color: "hsl(0 0% 98%)" }}
            >
              {text.home}
            </a>
          </div>
        </header>

        <main
          style={{
            display: "flex",
            minHeight: "calc(100vh - 70px)",
            flexDirection: "column",
            alignItems: "center",
            justifyContent: "center",
            gap: 20,
            padding: "24px",
            textAlign: "center",
          }}
        >
          <div
            style={{
              display: "flex",
              height: 80,
              width: 80,
              alignItems: "center",
              justifyContent: "center",
              borderRadius: "50%",
              background: "hsl(0 0% 12%)",
              border: "1px solid hsl(0 0% 18%)",
              fontSize: 36,
            }}
          >
            !
          </div>
          <h1 style={{ margin: 0, fontSize: 24, fontWeight: 600 }}>{text.title}</h1>
          <p style={{ margin: 0, maxWidth: 420, color: "hsl(0 0% 64%)", lineHeight: 1.5 }}>
            {text.description}
          </p>
          <button
            type="button"
            onClick={reset}
            style={{ ...buttonStyle, background: "hsl(0 0% 12%)", color: "hsl(0 0% 98%)", marginTop: 4 }}
          >
            {text.retry}
          </button>
        </main>
      </body>
    </html>
  );
}
