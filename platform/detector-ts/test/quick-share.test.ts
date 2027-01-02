import assert from "node:assert/strict";
import test from "node:test";
import { ShareMetadata } from "../src/share-metadata.ts";
import type { QuickShareRegistry } from "../src/story-registry.ts";

const origin = "https://www.instagram.com";
const cdn = "https://scontent.cdninstagram.com";
let profileAnchors: HTMLAnchorElement[] = [];
let pageNodes = new Map<string, object>();
let activeMedia: Element | undefined;
let activeDialog: Element | undefined;

Object.assign(globalThis, {
  location: new URL(`${origin}/`),
  getComputedStyle: () => ({ visibility: "visible", display: "block", opacity: "1", overflowX: "visible",
    overflowY: "visible" }),
  document: {
    body: { querySelectorAll: (selector: string) => selector === "img, video" && activeMedia ? [activeMedia] : [] },
    documentElement: { clientWidth: 400, clientHeight: 800 },
    querySelector: (value: string) => {
      if (value.startsWith("main") && !activeMedia) return {
        querySelectorAll: (selector: string) => selector === "a[href]" ? profileAnchors : [],
        querySelector: () => null,
      };
      return pageNodes.get(value) ?? null;
    },
    querySelectorAll: (selector: string) => {
      if (selector.startsWith('[role="dialog"]') && activeDialog) return [activeDialog];
      if (selector === "video" && activeMedia?.tagName === "VIDEO") return [activeMedia];
      return [];
    },
    elementsFromPoint: () => activeMedia ? [activeMedia] : [],
  },
});
const { activeStoryOrder, confirmedHighlightOrder, resolveSharedPage } = await import("../src/quick-share.ts");

function setup(path: string, source: QuickShareRegistry): void {
  profileAnchors = [];
  pageNodes = new Map();
  activeMedia = undefined;
  activeDialog = undefined;
  Object.assign(globalThis, {
    location: new URL(`${origin}${path}`),
    window: { __instaRushShareRegistry: () => source },
  });
}

function pageMetadata(path: string, tags: Record<string, string>): void {
  pageNodes.clear();
  pageNodes.set('link[rel="canonical"]', { href: `${origin}${path}` });
  for (const [property, content] of Object.entries(tags)) {
    pageNodes.set(`meta[property="${property}"]`, { content });
  }
}

function showMedia(
  kind: "image" | "video", url: string, options: { poster?: string; dialog?: boolean; mediaId?: string } = {},
): void {
  const bounds = () => ({ left: 10, top: 30, right: 390, bottom: 700, width: 380, height: 670 });
  if (options.dialog) {
    activeDialog = {
      querySelector: () => null,
      querySelectorAll: () => [activeMedia],
      getBoundingClientRect: bounds,
    } as unknown as Element;
  }
  activeMedia = {
    tagName: kind === "video" ? "VIDEO" : "IMG",
    currentSrc: url,
    poster: options.poster ?? "",
    naturalWidth: 380,
    naturalHeight: 670,
    videoWidth: 380,
    videoHeight: 670,
    getBoundingClientRect: bounds,
    getAttribute: () => null,
    querySelectorAll: () => [],
    closest: (selector: string) => {
      if (selector.startsWith('[role="dialog"]')) return activeDialog;
      if (selector.includes("[data-media-id]") && options.mediaId) return { getAttribute: () => options.mediaId };
      return null;
    },
  } as unknown as Element;
}

function photo(id: string, owner = "lucia") {
  return { id, media_type: 1, user: { username: owner }, image_versions2: { candidates: [
    { url: `${cdn}/${id}-thumb.jpg`, width: 320, height: 400 },
    { url: `${cdn}/${id}-full.jpg`, width: 1080, height: 1350 },
  ] } };
}

function registry(metadata: ShareMetadata, stories: QuickShareRegistry["storyLists"] = () => undefined) {
  return { metadata, storyLists: stories, highlightLists: () => undefined, genericHighlightLists: () => undefined };
}

test("a mixed carousel keeps Instagram order and the shared position", () => {
  const metadata = new ShareMetadata(id => id === "2" ? {
    url: `${cdn}/2.mp4`, audioUrl: `${cdn}/2.m4a`, width: 720, height: 1280,
  } : null);
  const items = [photo("1"), { id: "2", media_type: 2, display_url: `${cdn}/2-poster.jpg` }, photo("3")];
  metadata.observe({ id: "9", code: "Car", media_type: 8, carousel_media: items });
  items.forEach(item => metadata.observe(item));
  setup("/lucia/p/Car/?img_index=1", registry(metadata));
  const result = resolveSharedPage(`${origin}/p/Car/?img_index=2`);
  assert.equal(result.status, "media");
  if (!("items" in result) || !result.items) throw new Error("Missing carousel");
  assert.equal(result.kind, "carousel");
  assert.equal(result.selectedIndex, 1);
  assert.deepEqual(result.items.map(item => [item.kind, item.url]), [
    ["image", `${cdn}/1-full.jpg`], ["video", `${cdn}/2.mp4`], ["image", `${cdn}/3-full.jpg`],
  ]);
  assert.equal((result.items[1] as { audioUrl?: string }).audioUrl, `${cdn}/2.m4a`);
  assert.deepEqual(result.items.map(item => [item.width, item.height]), [[1080, 1350], [720, 1280], [1080, 1350]]);
});

test("pure photo metadata keeps previews separate and conflicting order is rejected", () => {
  const metadata = new ShareMetadata(() => null);
  const items = [photo("1"), photo("2")];
  metadata.observe({ id: "9", code: "Car", carousel_media: items });
  items.forEach(item => metadata.observe(item));
  setup("/p/Car/", registry(metadata));
  assert.equal(metadata.asset("1")?.previewUrl, `${cdn}/1-thumb.jpg`);
  assert.equal(resolveSharedPage(`${origin}/p/Car/`).status, "media");
  metadata.observe({ id: "9", code: "Car", carousel_media: [...items].reverse() });
  assert.equal(resolveSharedPage(`${origin}/p/Car/`).status, "unsupported");
});

test("lower resolution snapshots do not replace a carousel's best photo", () => {
  const metadata = new ShareMetadata(() => null);
  const items = [photo("1"), photo("2")];
  metadata.observe({ id: "9", code: "Car", carousel_media: items });
  items.forEach(item => metadata.observe(item));
  metadata.observe({
    id: "1", display_url: `${cdn}/1-medium.jpg`,
    dimensions: { width: 640, height: 800 }, thumbnail_src: `${cdn}/1-new-thumb.jpg`,
  });
  metadata.observe({ id: "1", display_url: `${cdn}/1-unknown.jpg` });

  setup("/p/Car/", registry(metadata));
  const result = resolveSharedPage(`${origin}/p/Car/`);
  if (result.status !== "media") throw new Error("Missing carousel");
  const first = result.items[0];
  assert.equal(first.url, `${cdn}/1-full.jpg`);
  assert.equal(first.previewUrl, `${cdn}/1-new-thumb.jpg`);
  assert.deepEqual([first.width, first.height], [1080, 1350]);

  metadata.observe({ id: "1", display_url: `${cdn}/1-fresh.jpg`, dimensions: { width: 1080, height: 1350 } });
  assert.equal(metadata.asset("1")?.url, `${cdn}/1-fresh.jpg`);
});

test("a photo uses the verified variant with the most pixels, including the direct display URL", () => {
  const metadata = new ShareMetadata(() => null);
  metadata.observe({
    id: "1", display_url: `${cdn}/1-portrait.jpg`, dimensions: { width: 1080, height: 1920 },
    display_resources: [
      { src: `${cdn}/1-wide.jpg`, config_width: 1200, config_height: 900 },
      { src: `${cdn}/1-thumb.jpg`, config_width: 320, config_height: 400 },
    ],
  });
  assert.equal(metadata.asset("1")?.url, `${cdn}/1-portrait.jpg`);
  assert.equal(metadata.asset("1")?.previewUrl, `${cdn}/1-thumb.jpg`);
  metadata.observe({
    id: "1", display_url: `${cdn}/1-larger.jpg`, dimensions: { width: 1440, height: 1920 },
  });
  assert.equal(metadata.asset("1")?.url, `${cdn}/1-larger.jpg`);
});

test("a single-video post can use its canonical player without an article timestamp", () => {
  const source = registry(new ShareMetadata(() => null));
  setup("/p/Video1/", source);
  pageMetadata("/reel/Video1/", { "og:image": `${cdn}/cover.jpg`, "og:type": "video.other" });
  showMedia("video", `${cdn}/video.mp4`, { poster: `${cdn}/cover.jpg?size=large`, dialog: true });
  const result = resolveSharedPage(`${origin}/p/Video1/`);
  assert.equal(result.status, "media");
  if (result.status !== "media") throw new Error("Missing video");
  assert.equal(result.kind, "post");
  assert.equal(result.items[0].url, `${cdn}/video.mp4`);

  showMedia("video", `${cdn}/other.mp4`, { poster: `${cdn}/other.jpg`, dialog: true });
  assert.equal(resolveSharedPage(`${origin}/p/Video1/`).status, "pending");
});

test("a canonical single-video post may use a CDN Open Graph video but does not save the cover as a photo", () => {
  const source = registry(new ShareMetadata(() => null));
  setup("/p/Video1/", source);
  pageMetadata("/p/Video1/", {
    "og:image": `${cdn}/cover.jpg`, "og:video": `${cdn}/playback?signature=fixture`, "og:video:type": "video/mp4",
  });
  const result = resolveSharedPage(`${origin}/p/Video1/`);
  if (result.status !== "media") throw new Error("Missing canonical video");
  assert.equal(result.items[0].url, `${cdn}/playback?signature=fixture`);
  assert.equal(result.items[0].kind, "video");

  showMedia("image", `${cdn}/cover.jpg`, { dialog: true });
  const modal = resolveSharedPage(`${origin}/p/Video1/`);
  if (modal.status !== "media") throw new Error("Missing video behind the canonical poster");
  assert.equal(modal.items[0].url, result.items[0].url);
  showMedia("image", `${cdn}/unrelated.jpg`, { dialog: true });
  assert.equal(resolveSharedPage(`${origin}/p/Video1/`).status, "pending");

  pageMetadata("/p/Video1/", { "og:image": `${cdn}/cover.jpg`, "og:video": `${origin}/embed/Video1/` });
  activeDialog = undefined;
  showMedia("image", `${cdn}/cover.jpg`);
  assert.equal(resolveSharedPage(`${origin}/p/Video1/`).status, "pending");
  pageMetadata("/p/Other/", { "og:video": `${cdn}/unrelated.mp4` });
  assert.equal(resolveSharedPage(`${origin}/p/Video1/`).status, "pending");
});

test("a reel's matching poster cannot override a conflicting player ID", () => {
  const metadata = new ShareMetadata(() => null);
  metadata.observe({ id: "101", shortcode: "Reel1", media_type: 2 });
  setup("/reel/Reel1/", registry(metadata));
  const target = `${origin}/reel/Reel1/`;
  pageMetadata("/reel/Reel1/", { "og:image": `${cdn}/cover.jpg` });
  showMedia("video", `${cdn}/different.mp4`, { poster: `${cdn}/cover.jpg`, mediaId: "102" });
  assert.equal(resolveSharedPage(target).status, "pending");

  showMedia("video", `${cdn}/reel.mp4`, { poster: `${cdn}/cover.jpg`, mediaId: "101" });
  const result = resolveSharedPage(target);
  if (result.status !== "media") throw new Error("Missing reel");
  assert.equal(result.kind, "reel");
  assert.equal(result.items[0].id, "101");
});

test("a directly shared reel can use its numeric player ID without a matching poster or timestamp", () => {
  const target = "/reel/Dhn6H7aKgDi/";
  setup(target, registry(new ShareMetadata(() => null)));
  pageMetadata(target, { "og:image": `${cdn}/placeholder.jpg` });
  showMedia("video", `${cdn}/reel.mp4`);
  assert.equal(resolveSharedPage(`${origin}${target}`).status, "pending");
  showMedia("video", `${cdn}/other.mp4`, { mediaId: "4064472820248871139" });
  assert.equal(resolveSharedPage(`${origin}${target}`).status, "pending");

  showMedia("video", `${cdn}/reel.mp4`, { mediaId: "4064472820248871138" });
  const result = resolveSharedPage(`${origin}${target}?gwpx=fixture`);
  if (result.status !== "media") throw new Error("Missing reel");
  assert.equal(result.kind, "reel");
  assert.equal(result.items[0].url, `${cdn}/reel.mp4`);

  pageMetadata("/reel/Other/", {});
  assert.equal(resolveSharedPage(`${origin}${target}`).status, "pending");
});

test("a reel without a tagged player can match the exact registered source by numeric ID", () => {
  const target = "/reel/Dhn6H7aKgDi/";
  const video = `${cdn}/reel.mp4?signature=fixture`;
  const metadata = new ShareMetadata(id => id === "4064472820248871138" ? { url: video } : null);
  setup(target, registry(metadata));
  showMedia("video", `${cdn}/reel.mp4?signature=other`);
  assert.equal(resolveSharedPage(`${origin}${target}`).status, "pending");

  showMedia("video", video);
  const result = resolveSharedPage(`${origin}${target}`);
  if (result.status !== "media") throw new Error("Missing reel");
  assert.equal(result.items[0].url, video);
});

test("a shared story resolves its requested file even if the Instagram viewer has advanced", () => {
  const metadata = new ShareMetadata(() => null);
  metadata.observe(photo("101"));
  metadata.observe(photo("102"));
  metadata.observe(photo("201", "another"));
  setup("/stories/lucia/102/", registry(metadata, owner => owner === "lucia" ? [["101", "102"]] : undefined));
  const selected = resolveSharedPage(`${origin}/stories/lucia/101/`);
  assert.equal(selected.status, "media");
  if (!("items" in selected) || !selected.items) throw new Error("Missing story");
  assert.deepEqual(selected.items.map(item => item.id), ["101"]);
  assert.equal(resolveSharedPage(`${origin}/stories/lucia/201/`).status, "pending");
  const all = resolveSharedPage(`${origin}/stories/lucia/`, true);
  if (!("items" in all) || !all.items) throw new Error("Missing stories");
  assert.deepEqual(all.items.map(item => item.id), ["101", "102"]);
});

test("a shared video story uses its matching poster when the viewer has no IDs or progress markers", () => {
  const metadata = new ShareMetadata(() => null);
  metadata.observe({ id: "101", media_type: 2, display_url: `${cdn}/first.jpg`, user: { username: "lucia" } });
  metadata.observe({ id: "102", media_type: 2, display_url: `${cdn}/second.jpg`, user: { username: "lucia" } });
  const source = registry(metadata, () => [["101", "102"]]);
  const target = `${origin}/stories/lucia/101/`;
  for (const path of ["/stories/lucia/101/", "/stories/lucia/"]) {
    setup(path, source);
    showMedia("video", `${cdn}/first.mp4`, { poster: `${cdn}/first.jpg` });
    const result = resolveSharedPage(target);
    if (result.status !== "media") throw new Error("Missing story");
    assert.equal(result.items[0].id, "101");
    assert.equal(result.items[0].url, `${cdn}/first.mp4`);

    showMedia("video", `${cdn}/second.mp4`, { poster: `${cdn}/second.jpg` });
    assert.equal(resolveSharedPage(target).status, "pending");
  }

  metadata.observe({ id: "102", media_type: 2, display_url: `${cdn}/first.jpg`, user: { username: "lucia" } });
  setup("/stories/lucia/101/", source);
  showMedia("video", `${cdn}/second.mp4`, { poster: `${cdn}/first.jpg` });
  assert.equal(resolveSharedPage(target).status, "pending");
});

test("a photo story may match its exact canonical preview but never just its route", () => {
  setup("/stories/lucia/101/", registry(new ShareMetadata(() => null)));
  const target = `${origin}/stories/lucia/101/`;
  showMedia("image", `${cdn}/photo.jpg`);
  assert.equal(resolveSharedPage(target).status, "pending");
  pageMetadata("/stories/lucia/101/", { "og:image": `${cdn}/photo.jpg` });
  const result = resolveSharedPage(target);
  if (result.status !== "media") throw new Error("Missing photo");
  assert.equal(result.items[0].id, "101");

  showMedia("image", `${cdn}/next.jpg`);
  assert.equal(resolveSharedPage(target).status, "pending");
});

test("a story without an owner in metadata can use its poster if the viewer omits the ID", () => {
  const metadata = new ShareMetadata(() => null);
  metadata.observe({ id: "101", media_type: 2, display_url: `${cdn}/first.jpg` });
  setup("/stories/lucia/", registry(metadata));
  const target = `${origin}/stories/lucia/101/`;
  showMedia("video", `${cdn}/first.mp4`, { poster: `${cdn}/first.jpg` });
  const result = resolveSharedPage(target);
  if (result.status !== "media") throw new Error("Missing story");
  assert.equal(result.items[0].id, "101");

  pageMetadata("/stories/lucia/102/", { "og:image": `${cdn}/first.jpg` });
  assert.equal(resolveSharedPage(target).status, "pending");
});

test("a directly shared story can use the detector's exact source when the registry lacks its owner and preview", () => {
  const id = "4064700293360818381";
  const video = `${cdn}/story.mp4?signature=fixture`;
  const metadata = new ShareMetadata(key => key === id ? { url: video } : null);
  const target = `/stories/zagacy.cl/${id}`;
  setup(target, registry(metadata));
  showMedia("video", video);
  const result = resolveSharedPage(`${origin}${target}?utm_source=ig_story_item_share&cnvx=fixture`);
  if (result.status !== "media") throw new Error("Missing story");
  assert.equal(result.items[0].id, id);
  assert.equal(result.items[0].url, video);

  showMedia("video", `${cdn}/next.mp4`);
  assert.equal(resolveSharedPage(`${origin}${target}`).status, "pending");
});

test("a playing story and its Open Graph preview cannot override the requested item", () => {
  const metadata = new ShareMetadata(() => null);
  metadata.observe({ id: "101", media_type: 2, display_url: `${cdn}/first.jpg` });
  setup("/stories/lucia/101/", registry(metadata));
  const target = `${origin}/stories/lucia/101/`;
  pageMetadata("/stories/lucia/101/", { "og:image": `${cdn}/next.jpg` });
  showMedia("video", `${cdn}/next.mp4`, { poster: `${cdn}/next.jpg` });
  assert.equal(resolveSharedPage(target).status, "pending");

  pageMetadata("/stories/lucia/101/", { "og:image": `${cdn}/first.jpg` });
  showMedia("video", `${cdn}/next.mp4`, { poster: `${cdn}/first.jpg`, mediaId: "102" });
  assert.equal(resolveSharedPage(target).status, "pending");
});

test("a short highlight resolves the shared item even when the page keeps its short URL", () => {
  const metadata = new ShareMetadata(() => null);
  for (const id of ["101", "102", "201"]) metadata.observe(photo(id));
  const short = "/s/aGlnaGxpZ2h0OjQ1Ng%3D%3D/";
  const source = {
    ...registry(metadata),
    highlightLists: (id: string) => id === "456" ? [["101", "102"]] : [["201"]],
  };
  for (const path of [short, "/stories/highlights/456/"]) {
    setup(`${path}?story_media_id=102_42`, source);
    const selected = resolveSharedPage(`${origin}${short}?story_media_id=101_42`);
    if (!("items" in selected) || !selected.items) throw new Error("Missing highlight");
    assert.equal(selected.kind, "highlight");
    assert.equal(selected.items[0]?.id, "101");
    assert.equal(resolveSharedPage(`${origin}${short}?story_media_id=201`).status, "pending");
    assert.equal(resolveSharedPage(`${origin}/stories/highlights/999/?story_media_id=201`).status, "pending");
  }
});

test("opening a profile highlight keeps the collection ordered and exposes available files", () => {
  const metadata = new ShareMetadata(id => id === "102" ? { url: `${cdn}/102.mp4`, audioUrl: `${cdn}/102.m4a` } : null);
  metadata.observe({ id: "101", media_type: 1, thumbnail_src: `${cdn}/101-thumb.jpg` });
  metadata.observe({ id: "102", media_type: 2, display_url: `${cdn}/102-poster.jpg` });
  metadata.observe(photo("103"));
  setup("/stories/highlights/456/", {
    ...registry(metadata),
    highlightLists: id => id === "456" ? [["101", "102", "103"]] : undefined,
  });

  const result = resolveSharedPage(`${origin}/stories/highlights/456/`, true);
  assert.equal(result.status, "media");
  if (result.status !== "media") throw new Error("Missing highlight collection");
  assert.equal(result.kind, "highlightCollection");
  assert.equal(result.selectedIndex, 1);
  assert.equal(result.incomplete, true);
  assert.deepEqual(result.items.map(({ id, url, audioUrl }) => [id, url, audioUrl]), [
    ["101", undefined, undefined],
    ["102", `${cdn}/102.mp4`, `${cdn}/102.m4a`],
    ["103", `${cdn}/103-full.jpg`, undefined],
  ]);
  assert.equal(resolveSharedPage(`${origin}/stories/highlights/999/`, true).status, "pending");
});

test("the profile lists only its own highlights and combines links with collection metadata", () => {
  const metadata = new ShareMetadata(() => null);
  metadata.observe({ username: "Lucia", highlight_reels: [
    { id: "highlight:456", title: "Trips", cover_media: { cropped_image_version: { url: `${cdn}/cover.jpg` } } },
    { id: "highlight:789", title: "Other", owner: { username: "another" } },
  ] });
  metadata.observe({ id: "highlight:555", title: "Other", user: { username: "another" } });
  metadata.observe({
    __typename: "GraphHighlightReel", id: "777", title: "Web collection", owner: { username: "lucia" },
    cover_media_cropped_thumbnail: { url: `${cdn}/web-cover.jpg` },
  });
  setup("/lucia/", registry(metadata));
  function link(href: string, textContent: string, excluded = false): HTMLAnchorElement {
    return {
      href, textContent, getAttribute: () => null, querySelector: () => null, closest: () => excluded ? {} : null,
    } as unknown as HTMLAnchorElement;
  }
  profileAnchors = [
    link(`${origin}/stories/highlights/222/`, "Concerts"),
    link(`${origin}/s/aGlnaGxpZ2h0OjQ1Ng%3D%3D/`, "Duplicate"),
    link(`${origin}/stories/highlights/456/`, "Duplicate"),
    link(`${origin}/stories/highlights/333/`, "From a dialog", true),
    link("https://example.com/stories/highlights/444/", "Off site"),
  ];
  const result = resolveSharedPage(`${origin}/lucia/`);
  if (result.status !== "profile") throw new Error("Missing profile highlights");
  assert.deepEqual(result.highlights.map(({ id, title, previewUrl }) => [id, title, previewUrl]), [
    ["222", "Concerts", undefined], ["456", "Trips", `${cdn}/cover.jpg`],
    ["777", "Web collection", `${cdn}/web-cover.jpg`],
  ]);
});

test("matching the active story disambiguates profile lists without reordering them", () => {
  const metadata = new ShareMetadata(() => null);
  ["101", "102", "103"].forEach(id => metadata.observe(photo(id)));
  const pool = [["101"], ["101", "102"], ["101", "103"]];
  const assetFor = (id: string) => metadata.asset(id);
  assert.deepEqual(
    activeStoryOrder(pool, { count: 2, index: 1 }, { kind: "image", previewUrl: `${cdn}/102-full.jpg` }, assetFor),
    ["101", "102"],
  );
  assert.equal(activeStoryOrder(pool, { count: 2, index: 0 }, { kind: "image", id: "101" }, assetFor), undefined);
  assert.equal(activeStoryOrder(pool, { count: 3, index: 1 }, { kind: "image" }, assetFor), undefined);
});

test("a generic highlight list requires the active item's ID or matching preview", () => {
  const metadata = new ShareMetadata(() => null);
  ["101", "102"].forEach(id => metadata.observe(photo(id)));
  const pool = [["101", "102"]];
  const position = { count: 2, index: 1 };
  const assetFor = (id: string) => metadata.asset(id);
  assert.equal(confirmedHighlightOrder(pool, position, { kind: "image" }, assetFor), undefined);
  assert.equal(confirmedHighlightOrder(pool, position, { kind: "image", id: "101" }, assetFor), undefined);
  assert.deepEqual(confirmedHighlightOrder(pool, position, { kind: "image", id: "102" }, assetFor), pool[0]);
  assert.deepEqual(
    confirmedHighlightOrder(pool, position, { kind: "image", previewUrl: `${cdn}/102-full.jpg` }, assetFor),
    pool[0],
  );
});

test("the profile model uses its own avatar and excludes posts belonging to a different account", () => {
  const metadata = new ShareMetadata(() => null);
  metadata.observe({
    username: "Lucia", profile_pic_url_hd: `${cdn}/avatar.jpg`, profile_pic_url: `${cdn}/avatar-small.jpg`,
    edge_owner_to_timeline_media: { edges: [
      { node: { ...photo("1"), shortcode: "Mine" } },
      { node: { ...photo("2", "another"), shortcode: "Other" } },
    ] },
  });
  setup("/lucia/", registry(metadata));
  const result = resolveSharedPage(`${origin}/lucia/`);
  assert.equal(result.status, "profile");
  if (!("posts" in result) || !result.posts) throw new Error("Missing profile");
  assert.deepEqual(result.posts.map(post => post.url), ["/p/Mine/"]);
  assert.equal(result.avatar?.url, `${cdn}/avatar.jpg`);
  assert.equal(result.avatar?.previewUrl, `${cdn}/avatar-small.jpg`);
  assert.equal(resolveSharedPage(`${origin}/another/`).status, "pending");
});
