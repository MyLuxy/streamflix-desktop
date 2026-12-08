import { act, cleanup, renderHook, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, expect, it, vi } from "vitest";
import { useGenreItems } from "@/hooks/useStreamflix";

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

it("fills sparse rows through empty pages, deduplicates titles and keeps existing cards while fetching", async () => {
  let finish: (value: Response) => void = () => {};
  const response = (items: unknown[], nextPage: number | null) =>
    ({ ok: true, json: async () => ({ items, nextPage }) }) as Response;
  const movie = { id: "one", type: "movie", title: "One" };
  const fetchMock = vi.fn()
    .mockResolvedValueOnce(response([movie], 2))
    .mockResolvedValueOnce(response([], 3))
    .mockImplementationOnce(() => new Promise<Response>((resolve) => { finish = resolve; }));
  vi.stubGlobal("fetch", fetchMock);
  const { result } = renderHook(() => useGenreItems("AnyMovie", "action"), { wrapper });
  await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(3));
  expect(result.current.data.map((item) => item.id)).toEqual(["one"]);
  expect(result.current.isFetching).toBe(true);
  await act(async () => finish(response([movie, { ...movie, id: "two" }], null)));
  await waitFor(() => expect(result.current.isFetching).toBe(false));
  expect(result.current.data.map((item) => item.id)).toEqual(["one", "two"]);
  expect(result.current.hasNextPage).toBe(false);
  expect(fetchMock.mock.calls.map(([url]) => new URL(url).searchParams.get("page"))).toEqual(["1", "2", "3"]);
});

it("bounds automatic requests and allows loading further pages explicitly", async () => {
  const fetchMock = vi.fn(async (url: string) => {
    const page = Number(new URL(url).searchParams.get("page"));
    return { ok: true, json: async () => ({ items: [], nextPage: page + 1 }) };
  });
  vi.stubGlobal("fetch", fetchMock);
  const { result } = renderHook(() => useGenreItems("AnyMovie", "comedy"), { wrapper });
  await waitFor(() => expect(result.current.dataUpdatedAt).toBeGreaterThan(0));
  await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(5));
  await waitFor(() => expect(result.current.isFetching).toBe(false));
  await act(async () => { await result.current.fetchNextPage(); });
  expect(fetchMock).toHaveBeenCalledTimes(6);
});
