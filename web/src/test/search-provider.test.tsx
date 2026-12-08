import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, expect, it, vi } from "vitest";
import { SearchPage } from "@/components/SearchPage";
import { PROVIDER_COOKIE, setSelectedProviderClient } from "@/lib/provider";
import { providerTagOf } from "@/lib/provider-tag";

const router = vi.hoisted(() => ({ replace: vi.fn() }));
vi.mock("next/navigation", () => ({
  useRouter: () => router,
  usePathname: () => "/it/search",
  useSearchParams: () => new URLSearchParams("q=matrix"),
}));
vi.mock("react-i18next", () => ({ useTranslation: () => ({ t: (key: string) => key }) }));

afterEach(() => {
  cleanup();
  document.cookie = `${PROVIDER_COOKIE}=; path=/; max-age=0`;
  vi.unstubAllGlobals();
});

function response(title: string) {
  return { ok: true, json: async () => [{ id: "same-id", title, type: "movie", poster: "/poster.jpg" }] } as Response;
}

function setup() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const onItemClick = vi.fn();
  const tree = <QueryClientProvider client={client}><SearchPage onItemClick={onItemClick} /></QueryClientProvider>;
  return { ...render(tree), onItemClick };
}

it("keeps cached results and click destinations separate for the same query on different providers", async () => {
  setSelectedProviderClient("Provider A");
  let finishB: (value: Response) => void = () => {};
  const fetchMock = vi.fn()
    .mockResolvedValueOnce(response("Result A"))
    .mockImplementationOnce(() => new Promise<Response>((resolve) => { finishB = resolve; }));
  vi.stubGlobal("fetch", fetchMock);
  const { onItemClick } = setup();
  await screen.findByText("Result A");

  act(() => setSelectedProviderClient("Provider B"));
  await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
  expect(screen.queryByText("Result A")).not.toBeInTheDocument();
  await act(async () => finishB(response("Result B")));
  fireEvent.click(await screen.findByText("Result B"));
  expect(providerTagOf(onItemClick.mock.calls[0][0].item)).toEqual({ provider: "Provider B", realId: "same-id" });

  act(() => setSelectedProviderClient("Provider A"));
  await screen.findByText("Result A");
  expect(screen.queryByText("Result B")).not.toBeInTheDocument();
  expect(fetchMock).toHaveBeenCalledTimes(2);
  expect(fetchMock.mock.calls.map(([url]) => new URL(url).searchParams.get("provider"))).toEqual(["Provider A", "Provider B"]);
});

it("cancels the previous provider request and ignores its late response", async () => {
  setSelectedProviderClient("Provider A");
  let finishA: (value: Response) => void = () => {};
  const fetchMock = vi.fn()
    // Deliberately ignore cancellation to simulate a response already in flight.
    .mockImplementationOnce(() => new Promise<Response>((resolve) => { finishA = resolve; }))
    .mockResolvedValueOnce(response("Result B"));
  vi.stubGlobal("fetch", fetchMock);
  setup();
  await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
  const previousSignal = fetchMock.mock.calls[0][1].signal as AbortSignal;
  act(() => setSelectedProviderClient("Provider B"));
  await screen.findByText("Result B");
  expect(previousSignal.aborted).toBe(true);
  await act(async () => finishA(response("Late result A")));
  expect(screen.queryByText("Late result A")).not.toBeInTheDocument();
  expect(screen.getByText("Result B")).toBeInTheDocument();
});
