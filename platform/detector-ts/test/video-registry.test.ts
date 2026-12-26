import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { runInNewContext } from "node:vm";
import { TextDecoder, TextEncoder } from "node:util";
import type { HighlightDiagnostics, StorySource } from "../src/shared.ts";

const origin = "https://www.instagram.com";
const cdn = "https://scontent.cdninstagram.com";
const poster = `${cdn}/poster.jpg`;
const firstVideo = `${cdn}/first.mp4`;
const secondVideo = `${cdn}/second.mp4`;
const bootstrap = readFileSync(new URL("../../../src/main/assets/detector-bootstrap.js", import.meta.url), "utf8");
const detector = readFileSync(new URL("../../../src/main/assets/detector.js", import.meta.url), "utf8");

function videoMetadata(pk: string, url: string) {
  return { pk, video_url: url, image_versions2: { candidates: [{ url: poster }] } };
}

function resolveVideo(
  pathname: string,
  entries: unknown[],
  options: { id?: string; poster?: string; allowReelPermalink?: boolean } = {},
) {
  const window: {
    top?: object;
    __instaRushStoryVideo?: (video: object, onlyVisibleVideo: boolean, allowReelPermalink?: boolean) => StorySource | null;
  } = {};
  window.top = window;
  // These registry fixtures do not run animation frames.
  Object.assign(window, { addEventListener() {}, requestAnimationFrame: () => 1 });
  runInNewContext(bootstrap, {
    window,
    location: { origin, pathname },
    document: { querySelectorAll: () => [{ textContent: JSON.stringify(entries) }] },
    MutationObserver: class { observe() {} },
    XMLHttpRequest: class { send() {} },
    URL,
  });
  assert.ok(window.__instaRushStoryVideo);
  return window.__instaRushStoryVideo(
    {
      closest: () => options.id ? { getAttribute: () => options.id } : null,
      poster: options.poster ?? "",
    },
    true,
    options.allowReelPermalink,
  );
}

test("resolves a reel by its player's ID even when the poster is shared", () => {
  const entries = [videoMetadata("101", firstVideo), videoMetadata("102", secondVideo)];
  const resolved = resolveVideo("/reel/ABC123/", entries, { id: "102", poster });
  assert.equal(resolved?.url, secondVideo);
});

test("resolves a video with a unique poster on a post or the home feed", () => {
  const entries = [videoMetadata("101", firstVideo)];
  assert.equal(resolveVideo("/p/ABC123/", entries, { poster })?.url, firstVideo);
  assert.equal(resolveVideo("/", entries, { poster })?.url, firstVideo);
});

test("does not guess from ambiguous posters, unidentified players, or mismatched IDs", () => {
  const entries = [videoMetadata("101", firstVideo), videoMetadata("102", secondVideo)];
  assert.equal(resolveVideo("/", entries, { poster }), null);
  assert.equal(resolveVideo("/p/ABC123/", entries.slice(0, 1)), null);
  assert.equal(resolveVideo("/reel/ABC123/", entries.slice(0, 1), { id: "999", poster }), null);
});

test("only a story may use its numeric route ID when no player match is available", () => {
  const entries = [videoMetadata("101", firstVideo)];
  assert.equal(resolveVideo("/stories/some.user/101/", entries)?.url, firstVideo);
  assert.equal(resolveVideo("/stories/highlights/101/", entries), null);
  assert.equal(resolveVideo("/p/101/", entries), null);
});

test("finds a reel by its exact code or shortcode when the detector allows the permalink", () => {
  const entries = [
    { ...videoMetadata("101", firstVideo), code: "AbC123" },
    { ...videoMetadata("102", secondVideo), shortcode: "XyZ456" },
  ];
  const permitted = { allowReelPermalink: true };
  assert.equal(resolveVideo("/reel/AbC123/", entries, permitted)?.url, firstVideo);
  assert.equal(resolveVideo("/reel/XyZ456", entries, permitted)?.url, secondVideo);
  assert.equal(resolveVideo("/reel/abc123/", entries, permitted), null);
  assert.equal(resolveVideo("/reel/AbC123/", entries), null);
});

test("the permalink cannot select a feed, carousel, or mismatched player video", () => {
  const entry = { ...videoMetadata("101", firstVideo), code: "AbC123" };
  const permitted = { allowReelPermalink: true };
  assert.equal(resolveVideo("/p/AbC123/", [entry], permitted), null);
  assert.equal(resolveVideo("/", [entry], permitted), null);
  assert.equal(resolveVideo("/reels/", [entry], permitted), null);
  assert.equal(resolveVideo("/some.user/reels/", [entry], permitted), null);
  assert.equal(resolveVideo("/some.user/reel/AbC123/extra/", [entry], permitted), null);
  assert.equal(resolveVideo("/stories/reel/AbC123/", [entry], permitted), null);
  assert.equal(resolveVideo("/reel/AbC123/", [{ ...entry, media_type: 8 }], permitted), null);
  assert.equal(resolveVideo("/reel/AbC123/", [entry], { ...permitted, id: "102" }), null);
  assert.equal(resolveVideo("/reel/AbC123/", [entry], { ...permitted, poster: `${cdn}/other.jpg` }), null);
});

test("ignores ambiguous shortcodes, including conflicting labels for the same media ID", () => {
  const entry = { ...videoMetadata("101", firstVideo), code: "AbC123" };
  const permitted = { allowReelPermalink: true };
  const duplicate = { ...videoMetadata("102", secondVideo), code: "AbC123" };
  assert.equal(resolveVideo("/reel/AbC123/", [entry, duplicate], permitted), null);
  assert.equal(resolveVideo("/reel/AbC123/", [{ ...entry, shortcode: "XyZ456" }], permitted), null);
  assert.equal(resolveVideo("/reel/AbC123/", [entry, { ...entry, code: "XyZ456" }], permitted), null);
});

function makePlayer(
  bounds: { left: number; top: number; right: number; bottom: number },
  closest: (selector: string) => object | null = () => null,
) {
  return {
    tagName: "VIDEO",
    currentSrc: `blob:${origin}/fixture`,
    getBoundingClientRect: () => bounds,
    getAttribute: () => null,
    querySelectorAll: () => [],
    closest,
    videoWidth: 360,
    videoHeight: 640,
  };
}

function detectInPage(
  pathname: string,
  scope: object,
  elementsFromPoint: (x: number, y: number) => object[],
  entries: unknown[],
  inDialog = false,
  includeDiagnostics = false,
  parseManifest?: () => object,
) {
  const context = {
    window: { get top() { return this; }, addEventListener() {}, requestAnimationFrame: () => 1 },
    location: new URL(pathname, origin),
    document: {
      documentElement: { clientWidth: 360, clientHeight: 760 },
      body: scope,
      querySelector: () => scope,
      querySelectorAll: (selector: string) => {
        if (selector === 'script[type="application/json"]') {
          return [{ textContent: JSON.stringify(entries) }];
        }
        return selector.startsWith('[role="dialog"]') && inDialog ? [scope] : [];
      },
      elementsFromPoint,
    },
    getComputedStyle: (element: { overflowX?: string }) => ({
      visibility: "visible", display: "block", opacity: "1", overflowX: element.overflowX ?? "visible",
      overflowY: "visible",
    }),
    MutationObserver: class { observe() {} },
    XMLHttpRequest: class { send() {} },
    DOMParser: class { parseFromString = parseManifest },
    atob,
    URL,
    URLSearchParams,
  };
  return runInNewContext(`${bootstrap}\n${detector}\nwindow.__instaRushDetect("test", ${includeDiagnostics});`, context);
}

function detectReel(pathname: string, otherPlayer = false, inDialog = false) {
  const bounds = { left: 0, top: 0, right: 360, bottom: 640 };
  const player = makePlayer(bounds);
  const secondPlayer = makePlayer({ ...bounds, top: 800, bottom: 1440 });
  const scope = {
    querySelectorAll: () => otherPlayer ? [player, secondPlayer] : [player],
    getBoundingClientRect: () => bounds,
    parentElement: null,
  };
  const entries = [{ ...videoMetadata("101", firstVideo), code: "AbC123" }];
  return detectInPage(pathname, scope, () => [player], entries, inDialog);
}

const thirdVideo = `${cdn}/third.mp4`;
const itemPoster = `${cdn}/item302.jpg`;

function makeHighlightProgress(
  fills: number[], marked: number[] = [], extraRow = false, translations: Record<number, number> = {},
) {
  const width = fills.length === 1 ? 350 : 24;
  const makeRow = () => {
    const segments = fills.map((fill, index) => {
      const left = 37 + index * (width + 2);
      const rect = (w: number, x = left) => ({ left: x, width: w, right: x + w, height: 2, top: 8, bottom: 10 });
      const translation = translations[index];
      const firstElementChild = translation === undefined
        ? { children: [], getBoundingClientRect: () => rect(fill) }
        : {
            children: [],
            style: { transform: `translateX(${translation}%)` },
            getBoundingClientRect: () => rect(width, left + width * translation / 100),
          };
      return {
        children: [firstElementChild],
        childElementCount: 1,
        firstElementChild,
        overflowX: "hidden",
        getBoundingClientRect: () => rect(width),
        matches: () => marked.includes(index),
        querySelector: () => null,
        querySelectorAll: () => [firstElementChild],
      };
    });
    return [{ children: segments }, ...segments, ...segments.map((segment) => segment.firstElementChild)];
  };
  const elements = [...makeRow(), ...(extraRow ? makeRow() : [])];
  return { parentElement: null, querySelectorAll: (selector: string) => selector === "*" ? elements : [] };
}

function detectInitialStory({
  owner = "story.owner",
  fills = [0, 0, 0],
  active = 1,
  conflictingLists = false,
  wrongType = false,
}: {
  owner?: string;
  fills?: number[];
  active?: number;
  conflictingLists?: boolean;
  wrongType?: boolean;
} = {}) {
  const bounds = { top: 0, left: 29, width: 378, height: 672, right: 407, bottom: 672 };
  const player = {
    ...makePlayer(bounds),
    parentElement: {
      ...makeHighlightProgress(fills, [], false, { [active]: -40 }),
      getBoundingClientRect: () => bounds,
    },
  };
  const items = [{ pk: "301", video_url: firstVideo }, { pk: "302", video_url: secondVideo }, { pk: "303" }];
  const reel = { reel_type: wrongType ? "highlight_reel" : "user_reel", user: { username: owner }, items };
  const reels = conflictingLists ? [reel, { ...reel, items: [...items].reverse() }] : [reel];
  const location = new URL(origin);
  const context = {
    window: { get top() { return this; }, addEventListener() {}, requestAnimationFrame: () => 1 },
    location,
    document: {
      documentElement: { clientWidth: 436, clientHeight: 720 },
      body: { querySelectorAll: () => [player] },
      querySelectorAll: () => [],
      elementsFromPoint: () => [player],
    },
    getComputedStyle: (element: { overflowX?: string }) => ({
      visibility: "visible", display: "block", opacity: "1", overflowX: element.overflowX ?? "visible",
      overflowY: "visible",
    }),
    MutationObserver: class { observe() {} },
    XMLHttpRequest: class {
      status = 200;
      responseURL = `${origin}/api/graphql`;
      responseType = "json";
      response = { data: { xdt_api__v1__feed__reels_media: { reels_media: reels } } };
      onLoad?: () => void;
      addEventListener(_type: string, listener: () => void) { this.onLoad = listener; }
      send() { this.onLoad?.(); }
    },
    URL,
  };
  runInNewContext(`${bootstrap}\nnew XMLHttpRequest().send();`, context);
  location.pathname = "/stories/Story.Owner/";
  return runInNewContext(`${detector}\nwindow.__instaRushDetect("test");`, context);
}

test("Detectar archivo resolves the active story on first open before the URL contains its item ID", () => {
  const payload = detectInitialStory();
  assert.equal(payload.status, "ready");
  assert.equal(payload.kind, "video");
  assert.equal(payload.url, secondVideo);
  assert.equal(detectInitialStory({ active: 0 }).url, firstVideo);
});

test("a story URL without an item ID requires a matching owner, segment and unambiguous list", () => {
  for (const options of [
    { owner: "another.owner" },
    { wrongType: true },
    { active: 2 }, // The matching slot contains a photo.
    { fills: [0, 0] },
    { active: -1 },
    { conflictingLists: true },
  ]) {
    assert.equal(detectInitialStory(options).status, "stream", JSON.stringify(options));
  }
});

function resolveHighlight(options: {
  fills?: number[];
  marked?: number[];
  collectionInData?: string;
  routeId?: string;
  poster?: string;
  extraRow?: boolean;
  conflictingList?: boolean;
  twoArraysInCollection?: boolean;
  photoAtActive?: boolean;
  shortList?: boolean;
  singleItem?: boolean;
  ancestorId?: string;
  multiplePlayers?: boolean;
  diagnostics?: HighlightDiagnostics;
  translations?: Record<number, number>;
  trackOverflow?: string;
} = {}) {
  const fills = options.fills ?? [24, 12, 0];
  const routeId = options.routeId ?? "999";
  const collectionInData = options.collectionInData ?? "999";
  const allItems = [
    { pk: "301", video_url: firstVideo },
    options.photoAtActive
      ? { pk: "302" }
      : { pk: "302", video_url: secondVideo, image_versions2: { candidates: [{ url: itemPoster }] } },
    { pk: "303", video_url: thirdVideo },
  ];
  const items = options.singleItem ? allItems.slice(0, 1) : options.shortList ? allItems.slice(0, 2) : allItems;
  const scriptText = options.twoArraysInCollection
    ? JSON.stringify({ highlight: { id: collectionInData, items, related: [...items].reverse() } })
    : JSON.stringify({ highlight: { id: collectionInData, items } });
  const scriptTexts = options.conflictingList
    ? [scriptText, JSON.stringify({ highlight: { id: collectionInData, items: [...items].reverse() } })]
    : [scriptText];
  const viewerWrapper = makeHighlightProgress(fills, options.marked, options.extraRow, options.translations);
  const window: {
    top?: object;
    __instaRushStoryVideo?: (
      video: object, onlyVisibleVideo: boolean, allowReelPermalink: boolean, diagnostics?: HighlightDiagnostics,
    ) => StorySource | null;
  } = {};
  window.top = window;
  Object.assign(window, { addEventListener() {}, requestAnimationFrame: () => 1 });
  runInNewContext(bootstrap, {
    window,
    location: { origin, pathname: `/stories/highlights/${routeId}/` },
    document: {
      querySelectorAll: (selector: string) =>
        selector === 'script[type="application/json"]' ? scriptTexts.map((textContent) => ({ textContent })) : [],
    },
    getComputedStyle: () => ({ overflowX: options.trackOverflow ?? "hidden" }),
    MutationObserver: class { observe() {} },
    XMLHttpRequest: class { send() {} },
    URL,
  });
  assert.ok(window.__instaRushStoryVideo);
  return window.__instaRushStoryVideo(
    {
      parentElement: viewerWrapper,
      closest: () => options.ancestorId ? { getAttribute: () => options.ancestorId } : null,
      poster: options.poster ?? "",
      getBoundingClientRect: () => ({ top: 0, left: 29, width: 378, height: 672, right: 407, bottom: 672 }),
    },
    !options.multiplePlayers,
    false,
    options.diagnostics,
  );
}

test("resolves the active highlight item by its playing segment", () => {
  assert.equal(resolveHighlight()?.url, secondVideo);
  assert.equal(resolveHighlight({ fills: [6, 24, 24] })?.url, firstVideo);
  // Completed segments may use an inset track narrower than the segment box.
  assert.equal(resolveHighlight({ fills: [22, 22, 10] })?.url, thirdVideo);
  // First item playing, with no completed segment before it.
  assert.equal(resolveHighlight({ fills: [12, 0, 0] })?.url, firstVideo);
  // An ancestor carrying the collection ID must not block positional resolution.
  assert.equal(resolveHighlight({ ancestorId: "999" })?.url, secondVideo);
});

test("does not guess a highlight item without one partial segment in the collection", () => {
  assert.equal(resolveHighlight({ fills: [0, 0, 0] }), null);
  assert.equal(resolveHighlight({ fills: [24, 24, 24] }), null);
  assert.equal(resolveHighlight({ fills: [12, 12, 0] }), null);
  assert.equal(resolveHighlight({ fills: [24, 12] }), null);
  assert.equal(resolveHighlight({ collectionInData: "888" }), null);
  assert.equal(resolveHighlight({ extraRow: true }), null);
  assert.equal(resolveHighlight({ conflictingList: true }), null);
  assert.equal(resolveHighlight({ twoArraysInCollection: true }), null);
  assert.equal(resolveHighlight({ photoAtActive: true }), null);
  assert.equal(resolveHighlight({ ancestorId: "998" }), null);
  assert.equal(resolveHighlight({ multiplePlayers: true }), null);
});

test("one verified highlight item does not need a partially filled track", () => {
  assert.equal(resolveHighlight({ singleItem: true, fills: [0] })?.url, firstVideo);
  assert.equal(resolveHighlight({ singleItem: true, fills: [12, 0, 0] }), null);
  assert.equal(resolveHighlight({ singleItem: true, fills: [] }), null);
  assert.equal(resolveHighlight({ fills: [0] }), null);
});

test("an explicit active marker can identify an unfilled track when the collection matches exactly", () => {
  const diagnostics: HighlightDiagnostics = {};
  assert.equal(resolveHighlight({ fills: [0, 0, 0], marked: [1], diagnostics })?.url, secondVideo);
  assert.deepEqual(diagnostics, { lookup: "position", segments: 3, index: 1 });
  assert.equal(resolveHighlight({ fills: [24, 0, 0], marked: [1] })?.url, secondVideo);
  assert.equal(resolveHighlight({ marked: [2] }), null);
  assert.equal(resolveHighlight({ fills: [0, 0, 0], marked: [0, 1] }), null);
  assert.equal(resolveHighlight({ fills: [0, 0, 0], marked: [1], shortList: true }), null);
});

test("resolves the clipped sliding fill without relying on a smaller bounding width", () => {
  for (const translation of [-100, -40.0538, 0]) {
    assert.equal(resolveHighlight({ fills: [0, 0, 0], translations: { 1: translation } })?.url, secondVideo);
  }
  assert.equal(resolveHighlight({ fills: [0, 0, 0], translations: { 0: -25, 1: -25 } }), null);
  assert.equal(resolveHighlight({ fills: [0, 0, 0], translations: { 1: -40 }, marked: [2] }), null);
  assert.equal(resolveHighlight({ fills: [0, 0, 0], translations: { 1: -40 }, trackOverflow: "visible" }), null);
  assert.equal(resolveHighlight({ fills: [0, 0, 0], translations: { 1: -40 }, photoAtActive: true }), null);
});

test("a short loaded prefix still resolves when the active index is inside it", () => {
  assert.equal(resolveHighlight({ shortList: true })?.url, secondVideo);
});

async function resolveHighlightGeneric(options: {
  ambiguous?: boolean;
  overflow?: boolean;
  ndjson?: boolean;
  anchoredEmptyScript?: boolean;
  raceFromHome?: boolean;
  shortGeneric?: boolean;
  prefixedCollection?: string;
  keyedCollection?: boolean;
  marked?: number[];
} = {}) {
  const wrapper = makeHighlightProgress(options.marked ? [0, 0, 0] : [24, 12, 0], options.marked);
  const items = [
    { pk: "301", video_url: firstVideo },
    { pk: "302", video_url: secondVideo },
    { pk: "303", video_url: thirdVideo },
  ];
  const permutations = [
    items,
    [...items].reverse(),
    [items[1], items[0], items[2]],
    [items[2], items[0], items[1]],
    [items[1], items[2], items[0]],
  ];
  const payload = options.keyedCollection
    ? { reels: { "highlight:999": { items } } }
    : options.prefixedCollection
      ? { reels_media: [{ id: options.prefixedCollection, items }] }
      : options.overflow
    ? Object.fromEntries(permutations.map((list, i) => [`list${i}`, list]))
    : options.ambiguous
      ? { a: items, b: [...items].reverse() }
      : { items: options.shortGeneric ? items.slice(0, 2) : items };
  const locationMock = { origin, pathname: options.raceFromHome ? "/" : "/stories/highlights/999/" };
  const payloadText = options.ndjson ? JSON.stringify(payload) + "\n{}" : JSON.stringify(payload);
  const scripts = options.anchoredEmptyScript
    ? [{ textContent: JSON.stringify({ highlight: { id: "999", nested: { items } } }) }]
    : [];
  const window: { top?: object; fetch: typeof fetch; __instaRushStoryVideo?: (v: object, o: boolean, a?: boolean) => StorySource | null } =
    {} as typeof window;
  window.top = window;
  Object.assign(window, { addEventListener() {}, requestAnimationFrame: () => 1 } as Partial<typeof window>);
  const encoder = new TextEncoder();
  const makeResponse = () => {
    let sent = false;
    const reader = {
      read: async () => {
        if (sent) return { done: true, value: undefined };
        sent = true;
        if (options.raceFromHome) locationMock.pathname = "/stories/highlights/999/";
        return { done: false, value: encoder.encode(payloadText) };
      },
      cancel: async () => {},
    };
    const body = { getReader: () => reader };
    return {
      ok: true, status: 200, url: "https://www.instagram.com/api/graphql",
      headers: { get: () => null }, body, clone: () => ({ body }),
    } as unknown as Response;
  };
  window.fetch = (async () => makeResponse()) as typeof fetch;
  runInNewContext(bootstrap, {
    window,
    location: locationMock,
    document: {
      querySelectorAll: (selector: string) =>
        selector === 'script[type="application/json"]' ? scripts : [],
    },
    MutationObserver: class { observe() {} },
    XMLHttpRequest: class { send() {} },
    TextDecoder,
    TextEncoder,
    URL,
  });
  assert.ok(window.__instaRushStoryVideo);
  await window.fetch("https://www.instagram.com/api/graphql");
  await new Promise((r) => setTimeout(r, 30));
  return window.__instaRushStoryVideo(
    {
      parentElement: wrapper,
      closest: () => null,
      poster: "",
      getBoundingClientRect: () => ({ top: 0, left: 29, width: 378, height: 672, right: 407, bottom: 672 }),
    },
    true,
    false,
  );
}

test("a network-only generic list resolves by segment count but not when ambiguous", async () => {
  assert.equal((await resolveHighlightGeneric())?.url, secondVideo);
  assert.equal(await resolveHighlightGeneric({ ambiguous: true }), null);
  assert.equal(await resolveHighlightGeneric({ overflow: true }), null);
  assert.equal((await resolveHighlightGeneric({ ndjson: true }))?.url, secondVideo);
  // A short generic list is never treated as a collection prefix.
  assert.equal(await resolveHighlightGeneric({ shortGeneric: true }), null);
  // A response started outside the highlight must not be reattributed to it.
  assert.equal(await resolveHighlightGeneric({ raceFromHome: true }), null);
});

test("an empty anchored collection does not block the generic network list", async () => {
  assert.equal((await resolveHighlightGeneric({ anchoredEmptyScript: true }))?.url, secondVideo);
});

test("highlight metadata prefetched before navigation still works when it identifies the collection", async () => {
  assert.equal((await resolveHighlightGeneric({ raceFromHome: true, prefixedCollection: "highlight:999" }))?.url,
    secondVideo);
  assert.equal((await resolveHighlightGeneric({ raceFromHome: true, keyedCollection: true }))?.url, secondVideo);
  assert.equal(await resolveHighlightGeneric({ prefixedCollection: "highlight:888" }), null);
  assert.equal(await resolveHighlightGeneric({ marked: [1] }), null);
});

test("a conflicting poster vetoes the active highlight item", () => {
  assert.equal(resolveHighlight({ poster: itemPoster })?.url, secondVideo);
  assert.equal(resolveHighlight({ poster: `${cdn}/other.jpg` }), null);
});

test("Detectar archivo still selects the visible highlight photo", () => {
  const bounds = { left: 0, top: 0, right: 360, bottom: 640 };
  const image = {
    tagName: "IMG",
    currentSrc: itemPoster,
    getBoundingClientRect: () => bounds,
    closest: () => null,
    naturalWidth: 360,
    naturalHeight: 640,
  };
  const hiddenVideo = makePlayer({ ...bounds, top: 800, bottom: 1440 });
  const scope = { querySelectorAll: () => [image, hiddenVideo] };
  const result = detectInPage("/stories/highlights/999/", scope, () => [image], [], false, true);
  assert.equal(result.status, "ready");
  assert.equal(result.kind, "image");
  assert.equal(result.url, itemPoster);
  assert.equal(result.diagnostics.selectedKind, "image");
});

test("Detectar archivo resolves separate tracks when a highlight player exposes a DASH URL", () => {
  const audioUrl = `${cdn}/audio.mp4`;
  const track = (url: string, mime: string, codec: string) => ({
    getAttribute: (name: string) => ({ mimeType: mime, codecs: codec })[name as "mimeType" | "codecs"] ?? null,
    parentElement: mime === "video/mp4" ? {
      getAttribute: (name: string) => ({ width: "1080", height: "1920" })[name as "width" | "height"] ?? null,
    } : null,
    children: [{ localName: "BaseURL", textContent: url }],
  });
  const tracks = [track(firstVideo, "video/mp4", "avc1"), track(audioUrl, "audio/mp4", "mp4a")];
  const parseManifest = () => ({
    documentElement: {
      localName: "MPD",
      getAttribute: () => null,
      querySelector: () => null,
      querySelectorAll: (selector: string) =>
        selector === "Period" ? [{}] : selector === "AdaptationSet > Representation" ? tracks : [],
    },
  });
  const bounds = { left: 29, top: 0, right: 407, bottom: 672, width: 378, height: 672 };
  const player = {
    ...makePlayer(bounds),
    currentSrc: `${cdn}/stream.mpd`,
    parentElement: { ...makeHighlightProgress([0]), getBoundingClientRect: () => bounds },
  };
  const scope = { querySelectorAll: () => [player] };
  const entries = [{ id: "highlight:999", items: [{ pk: "301", dash_info: { video_dash_manifest: "<MPD/>" } }] }];
  for (const path of ["/stories/highlights/999/", "/s/aGlnaGxpZ2h0Ojk5OQ/"]) {
    const result = detectInPage(path, scope, () => [player], entries, false, true, parseManifest);
    assert.equal(result.status, "ready");
    assert.equal(result.kind, "video");
    assert.equal(result.url, firstVideo);
    assert.equal(result.audioUrl, audioUrl);
    assert.deepEqual([result.width, result.height], [1080, 1920]);
    assert.equal(result.diagnostics.highlight.lookup, "position");
  }
});

test("a short highlight cannot select an image from the landing page", () => {
  const bounds = { left: 0, top: 0, right: 360, bottom: 640 };
  const image = {
    tagName: "IMG", currentSrc: itemPoster, getBoundingClientRect: () => bounds,
    closest: () => null, naturalWidth: 360, naturalHeight: 640,
  };
  const scope = { querySelectorAll: () => [image] };
  const path = "/s/aGlnaGxpZ2h0Ojk5OQ/";
  assert.equal(detectInPage(path, scope, () => [image], []).status, "empty");

  const storyImage = {
    ...image,
    parentElement: { ...makeHighlightProgress([24, 12, 0]), getBoundingClientRect: () => bounds },
  };
  const viewer = { querySelectorAll: () => [storyImage] };
  assert.equal(detectInPage(path, viewer, () => [storyImage], []).url, itemPoster);
});

test("the detector uses the reel permalink only with one player and no visible dialog", () => {
  for (const pathname of ["/reel/AbC123/", "/some.user/reel/AbC123/"]) {
    const payload = detectReel(pathname);
    assert.equal(payload.status, "ready", pathname);
    assert.equal(payload.url, firstVideo, pathname);
    assert.equal(detectReel(pathname, true).status, "stream", pathname);
    assert.equal(detectReel(pathname, false, true).status, "stream", pathname);
  }
});

interface FeedOptions {
  links?: string[];
  otherPlayer?: boolean;
  dialog?: boolean;
  duplicateCode?: boolean;
}

function detectFeed(options: FeedOptions = {}) {
  const upperBounds = { left: 0, top: 0, right: 360, bottom: 210 };
  const lowerBounds = { left: 0, top: 240, right: 360, bottom: 700 };
  const createPost = (bounds: typeof upperBounds, links: string[], otherPlayer = false) => {
    const player = makePlayer(bounds, (selector) => {
      if (selector.includes("dialog")) return options.dialog ? {} : null;
      return selector.includes("article") ? post : null;
    });
    const post = {
      querySelectorAll: (selector: string) => {
        if (selector === "video") return otherPlayer ? [player, {}] : [player];
        return links.map((href) => {
          const anchor = { href, closest: () => post };
          return { closest: (query: string) => query.startsWith("a[") ? anchor : post };
        });
      },
    };
    return player;
  };
  const upper = createPost(upperBounds, [`${origin}/p/Top123/`]);
  const lower = createPost(
    lowerBounds,
    options.links ?? [`${origin}/some.user/reel/Target456/`],
    options.otherPlayer,
  );
  const scope = {
    querySelectorAll: () => [upper, lower],
    getBoundingClientRect: () => ({ left: 0, top: 0, right: 360, bottom: 760 }),
    parentElement: null,
  };
  const entries = [
    { ...videoMetadata("101", firstVideo), code: "Top123" },
    { ...videoMetadata("102", secondVideo), shortcode: "Target456" },
  ];
  if (options.duplicateCode) entries.push({ ...videoMetadata("103", firstVideo), code: "Target456" });
  return detectInPage("/", scope, (_, y) => [y < lowerBounds.top ? upper : lower], entries, options.dialog);
}

test("when two feed posts are visible, resolves the selected video's own timestamp link", () => {
  for (const links of [undefined, [`${origin}/p/Target456/`, `${origin}/reel/Target456/`]]) {
    const payload = detectFeed({ links });
    assert.equal(payload.status, "ready");
    assert.equal(payload.url, secondVideo);
  }
});

test("rejects feed timestamp links with an ambiguous identity", () => {
  for (const options of [
    { links: [] },
    { links: ["https://example.com/reel/Target456/"] },
    { links: [`${origin}/stories/reel/Target456/`] },
    { links: [`${origin}/reel/Target456/`, `${origin}/p/Top123/`] },
    { otherPlayer: true },
    { dialog: true },
    { duplicateCode: true },
  ]) {
    assert.equal(detectFeed(options).status, "stream", JSON.stringify(options));
  }
});

interface CarouselOptions {
  markerIndex?: number;
  slideCount?: number;
  markerCount?: number;
  conflictingMetadata?: boolean;
}

function detectFeedCarousel({
  markerIndex = 2,
  slideCount = 3,
  markerCount = 3,
  conflictingMetadata = false,
}: CarouselOptions = {}) {
  const bounds = { left: 0, top: 120, right: 360, bottom: 640 };
  const list = {
    tagName: "UL",
    closest: () => article,
    children: Array.from({ length: slideCount }, () => ({ tagName: "LI" })),
  };
  const slide = { tagName: "LI", parentElement: list };
  list.children[2] = slide;
  const dotGroup = { children: Array.from({ length: markerCount }, () => ({ matches: (): boolean => true })) };
  const marker = { closest: () => article, matches: () => true, parentElement: dotGroup };
  if (markerIndex >= 0) dotGroup.children[markerIndex] = marker;
  const player = makePlayer(bounds, (selector) => {
    if (selector === "li") return slide;
    return selector.includes("article") ? article : null;
  });
  const anchor = { href: `${origin}/p/Carousel123/`, closest: () => article };
  const article = {
    querySelectorAll: (selector: string) => {
      if (selector === "video") return [player];
      if (selector.startsWith("button")) return markerIndex >= 0 ? [marker] : [];
      return [{ closest: (query: string) => query.startsWith("a[") ? anchor : article }];
    },
  };
  const scope = { querySelectorAll: () => [player] };
  const items = [
    { pk: "201", media_type: 1 },
    { ...videoMetadata("202", firstVideo), media_type: 2 },
    { ...videoMetadata("203", secondVideo), media_type: 2 },
  ];
  const record = { pk: "200", code: "Carousel123", media_type: 8, carousel_media: items };
  const entries = [record];
  if (conflictingMetadata) entries.push({ ...record, carousel_media: [...items].reverse() });
  return detectInPage("/", scope, () => [player], entries);
}

test("resolves the active carousel video when its slide and selected indicator agree", () => {
  const payload = detectFeedCarousel();
  assert.equal(payload.status, "ready");
  assert.equal(payload.url, secondVideo);
});

test("does not guess a carousel video when the position, indicator, or metadata disagree", () => {
  for (const options of [
    { markerIndex: -1 },
    { markerIndex: 1 },
    { slideCount: 4 },
    { markerCount: 4 },
    { conflictingMetadata: true },
  ]) {
    assert.equal(detectFeedCarousel(options).status, "stream", JSON.stringify(options));
  }
});

function detectPostCarousel({
  query = "?img_index=5",
  slideIndex = 4,
  shift = 0,
  timestampCode = "Carousel123",
  viewerOverflowX = "auto",
  inDialog = false,
  conflictingMetadata = false,
}: {
  query?: string;
  slideIndex?: number;
  shift?: number;
  timestampCode?: string;
  viewerOverflowX?: string;
  inDialog?: boolean;
  conflictingMetadata?: boolean;
} = {}) {
  const width = 359.6875;
  const frame = { left: 0, right: width, width, top: 100, bottom: 640 };
  const bounds = { ...frame, left: shift, right: frame.right + shift };
  const list = {
    tagName: "UL",
    // Instagram keeps a spacer and nearby slides rather than all six items.
    children: Array.from({ length: 3 }, () => ({ tagName: "LI" })),
    // A mobile viewer opened from the profile may lack data-interactable.
    closest: (selector: string) => selector === '[role="presentation"]' ? viewer : null,
  };
  const viewer = { closest: () => article, getBoundingClientRect: () => frame, overflowX: viewerOverflowX };
  const player = makePlayer(bounds, (selector) => {
    if (selector === "li") return slide;
    if (selector.includes("dialog")) return inDialog ? scope : null;
    return selector.includes("article") ? article : null;
  });
  const slide = {
    tagName: "LI",
    parentElement: list,
    style: { transform: `translateX(${(width * slideIndex).toFixed(3)}px)` },
    getBoundingClientRect: () => bounds,
    hasAttribute: () => false,
    querySelectorAll: () => [player],
  };
  list.children[2] = slide;
  const anchor = { href: `${origin}/some.user/p/${timestampCode}/`, closest: () => article };
  const article = {
    querySelectorAll: () => [{ closest: (selector: string) => selector.startsWith("a[") ? anchor : article }],
  };
  const scope = { querySelectorAll: () => [player], getBoundingClientRect: () => frame };
  const items = [
    videoMetadata("201", firstVideo),
    { pk: "202" },
    { pk: "203" },
    { pk: "204" },
    videoMetadata("205", secondVideo),
    { pk: "206" },
  ];
  const record = { pk: "200", code: "Carousel123", media_type: 8, carousel_media: items };
  const entries = conflictingMetadata ? [record, { ...record, carousel_media: [...items].reverse() }] : [record];
  return detectInPage(`/p/Carousel123/${query}`, scope, () => [player], entries, inDialog);
}

test("Detectar archivo matches a virtualized carousel video on the post opened from a profile", () => {
  const payload = detectPostCarousel();
  assert.equal(payload.status, "ready");
  assert.equal(payload.url, secondVideo);
  assert.equal(detectPostCarousel({ query: "", slideIndex: 0 }).url, firstVideo);
});

test("does not use a post carousel index that contradicts the visible slide or its post", () => {
  for (const options of [
    { query: "?img_index=1" },
    { query: "?img_index=5&img_index=1" },
    { query: "?img_index=05" },
    { query: "?img_index=7", slideIndex: 6 },
    { query: "?img_index=2", slideIndex: 1 }, // The matched item is a photo.
    { query: "" },
    { shift: 60 },
    { viewerOverflowX: "visible" },
    { timestampCode: "OtherPost" },
    { inDialog: true },
    { conflictingMetadata: true },
  ]) {
    assert.equal(detectPostCarousel(options).status, "stream", JSON.stringify(options));
  }
});
