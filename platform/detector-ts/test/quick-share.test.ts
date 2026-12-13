import assert from "node:assert/strict";
import test from "node:test";
import { ShareMetadata } from "../src/share-metadata.ts";
import type { QuickShareRegistry } from "../src/story-registry.ts";

const origin = "https://www.instagram.com";
const cdn = "https://scontent.cdninstagram.com";

Object.assign(globalThis, {
  location: new URL(`${origin}/`),
  document: {
    body: { querySelectorAll: () => [] },
    documentElement: { clientWidth: 400, clientHeight: 800 },
    querySelector: (value: string) => value.startsWith("main") ? {
      querySelectorAll: () => [],
      querySelector: () => null,
    } : null,
    querySelectorAll: () => [],
  },
});
const { activeStoryOrder, resolveSharedPage } = await import("../src/quick-share.ts");

function setup(path: string, source: QuickShareRegistry): void {
  Object.assign(globalThis, {
    location: new URL(`${origin}${path}`),
    window: { __instaRushShareRegistry: () => source },
  });
}

function photo(id: string, owner = "lucia") {
  return { id, media_type: 1, user: { username: owner }, image_versions2: { candidates: [
    { url: `${cdn}/${id}-thumb.jpg`, width: 320 },
    { url: `${cdn}/${id}-full.jpg`, width: 1080 },
  ] } };
}

function registry(metadata: ShareMetadata, stories: QuickShareRegistry["storyLists"] = () => undefined) {
  return { metadata, storyLists: stories, highlightLists: () => undefined };
}

test("a mixed carousel keeps Instagram order and the shared position", () => {
  const metadata = new ShareMetadata(id => id === "2" ? { url: `${cdn}/2.mp4`, audioUrl: `${cdn}/2.m4a` } : null);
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
