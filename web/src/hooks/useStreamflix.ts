"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { useEffect } from "react";
import { BACKEND_URL } from "@/lib/backend";
import type { BackendShow } from "@/lib/streamflix-mapping";

export interface StreamflixEpisode {
  id: string;
  number: number;
  title: string | null;
  overview: string | null;
  poster: string | null;
}

// same shape as the old TMDB hook but against our backend, keyed by season NUMBER not an opaque id
export function useSeasonEpisodes(provider: string, tvId: string, seasonNumber: number | null) {
  return useQuery({
    queryKey: ["streamflix", "episodes", provider, tvId, seasonNumber],
    queryFn: async (): Promise<StreamflixEpisode[]> => {
      const res = await fetch(
        `${BACKEND_URL}/api/episodes?provider=${encodeURIComponent(provider)}&tvId=${encodeURIComponent(tvId)}&seasonNumber=${seasonNumber}`,
      );
      if (!res.ok) throw new Error(`episodes fetch failed: ${res.status}`);
      return res.json();
    },
    enabled: seasonNumber !== null && seasonNumber >= 0,
    staleTime: 1000 * 60 * 5,
  });
}

// watchlist posters are cached forever in localStorage, provider CDN domains rotate over time so a stale
// one can 404; WatchlistPage calls this on image error to pull a current url and patch the stored entry
export async function fetchFreshPoster(
  provider: string,
  mediaType: "movie" | "tv",
  id: string,
): Promise<string | null> {
  const endpoint = mediaType === "tv" ? "tvshow" : "movie";
  const res = await fetch(
    `${BACKEND_URL}/api/${endpoint}?provider=${encodeURIComponent(provider)}&id=${encodeURIComponent(id)}`,
  );
  if (!res.ok) return null;
  const data: BackendShow = await res.json();
  return data.poster ?? data.banner ?? null;
}

// each custom genre row (custom-home-sections.ts) gets its own query, loads/fails independently
export function useGenreItems(provider: string, genreId: string, enabled = true) {
  const query = useInfiniteQuery({
    queryKey: ["streamflix", "genre", "paged", provider, genreId],
    initialPageParam: 1,
    queryFn: async ({ pageParam, signal }): Promise<{ items: BackendShow[]; nextPage?: number | null }> => {
      const res = await fetch(
        `${BACKEND_URL}/api/genre?provider=${encodeURIComponent(provider)}&id=${encodeURIComponent(genreId)}&page=${pageParam}`,
        { signal },
      );
      if (!res.ok) throw new Error(`genre fetch failed: ${res.status}`);
      const data = await res.json();
      return { items: data.items ?? [], nextPage: data.nextPage };
    },
    getNextPageParam: (lastPage) => lastPage.nextPage ?? undefined,
    enabled,
    staleTime: provider === "AnyMovie" ? 0 : 1000 * 60 * 15,
  });
  const data = Array.from(new Map(query.data?.pages.flatMap((page) => page.items)
    .map((item) => [`${item.type}:${item.id}`, item])).values());

  // Fill sparse verified rows progressively; an empty filtered page is not the end of the catalog.
  const { hasNextPage, isFetching, isError, fetchNextPage } = query;
  const pageCount = query.data?.pages.length ?? 0;
  useEffect(() => {
    if (enabled && hasNextPage && !isFetching && !isError && data.length < 20 && pageCount < 5) {
      void fetchNextPage();
    }
  }, [enabled, hasNextPage, isFetching, isError, fetchNextPage, data.length, pageCount]);

  return { ...query, data };
}

export interface StreamflixProvider {
  name: string;
  language: string;
  movies: boolean;
  tvShows: boolean;
  logo: string;
  iptv: boolean;
  customHost?: string | null;
}

// stub: providers have no global queryable genre taxonomy, always resolves empty instead of a fake endpoint
export function useGenres(_type: "movie" | "tv") {
  return { data: undefined as { genres: { id: number; name: string }[] } | undefined, isLoading: false };
}

export function useProviders() {
  return useQuery({
    queryKey: ["streamflix", "providers"],
    queryFn: async (): Promise<StreamflixProvider[]> => {
      const res = await fetch(`${BACKEND_URL}/api/providers`);
      if (!res.ok) throw new Error(`providers fetch failed: ${res.status}`);
      return res.json();
    },
    staleTime: 1000 * 60 * 60,
  });
}

export interface StreamflixSearchItem {
  id: string;
  title: string;
  type: "movie" | "tv";
  poster: string | null;
  banner: string | null;
  overview: string | null;
  rating: number | null;
  released: string | null;
}

// Shared request for provider-scoped search queries.
export async function searchStreamflix(provider: string, query: string, signal?: AbortSignal): Promise<StreamflixSearchItem[]> {
  const res = await fetch(`${BACKEND_URL}/api/search?provider=${encodeURIComponent(provider)}&q=${encodeURIComponent(query)}`, { signal });
  if (!res.ok) throw new Error(`search failed: ${res.status}`);
  return res.json();
}

// live search against the currently selected provider's own catalog
export function useStreamflixSearch(provider: string, query: string, enabled = true) {
  return useQuery({
    queryKey: ["streamflix", "search", provider, query],
    queryFn: ({ signal }) => searchStreamflix(provider, query, signal),
    enabled: enabled && query.trim().length >= 2,
    staleTime: provider === "AnyMovie" ? 0 : 1000 * 60 * 2,
  });
}

export interface StreamServer {
  id: string;
  name: string;
}

export interface StreamResult {
  success: boolean;
  manifestUrl?: string;
  // "direct" is a plain file (mp4 etc) the browser can just play natively, no hls.js needed
  type?: "hls" | "direct";
  subtitles: { label: string; url: string; default: boolean }[];
  servers?: StreamServer[];
  error?: string;
  // true only when every server checked gave a clean "not there" answer, never on a network/parse error
  notFound?: boolean;
}

// resolves a playable stream, returning a proxy-rewritten manifest URL ready to hand to hls.js
export async function resolveStream(
  provider: string,
  itemId: string,
  type: "movie" | "tv",
  seasonNumber?: number,
  episodeId?: string,
  episodeNumber?: number,
  serverId?: string,
): Promise<StreamResult> {
  const res = await fetch(`${BACKEND_URL}/api/stream`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ provider, itemId, type, seasonNumber, episodeId, episodeNumber, serverId }),
  });
  if (!res.ok) return { success: false, subtitles: [], error: `HTTP ${res.status}` };
  return res.json();
}
