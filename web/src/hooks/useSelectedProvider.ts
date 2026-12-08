"use client";

import { useSyncExternalStore } from "react";
import { DEFAULT_PROVIDER, getSelectedProviderClient, PROVIDER_CHANGED_EVENT } from "@/lib/provider";

function subscribe(onChange: () => void) {
  window.addEventListener(PROVIDER_CHANGED_EVENT, onChange);
  // Cookies are shared across tabs; refresh the selection when returning to this tab.
  window.addEventListener("focus", onChange);
  window.addEventListener("pageshow", onChange);
  return () => {
    window.removeEventListener(PROVIDER_CHANGED_EVENT, onChange);
    window.removeEventListener("focus", onChange);
    window.removeEventListener("pageshow", onChange);
  };
}

export function useSelectedProvider() {
  return useSyncExternalStore(subscribe, getSelectedProviderClient, () => DEFAULT_PROVIDER);
}
