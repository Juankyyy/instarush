import assert from "node:assert/strict";
import test from "node:test";
import { ShareMetadata } from "../src/share-metadata.ts";
import type { QuickShareRegistry } from "../src/story-registry.ts";

const origin = "https://www.instagram.com";
const cdn = "https://scontent.cdninstagram.com";
let profileAnchors: HTMLAnchorElement[] = [];

Object.assign(globalThis, {
  location: new URL(`${origin}/`),
  document: {
    body: { querySelectorAll: () => [] },
    documentElement: { clientWidth: 400, clientHeight: 800 },
    querySelector: (value: string) => value.startsWith("main") ? {
      querySelectorAll: (selector: string) => selector === "a[href]" ? profileAnchors : [],
      querySelector: () => null,
    } : null,
    querySelectorAll: () => [],
  },
});
const { activeStoryOrder, confirmedHighlightOrder, resolveSharedPage } = await import("../src/quick-share.ts");

function setup(path: string, source: QuickShareRegistry): void {
  profileAnchors = [];
  Object.assign(globalThis, {
    location: new URL(`${origin}${path}`),
    window: { __instaRushShareRegistry: () => source },
  });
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
