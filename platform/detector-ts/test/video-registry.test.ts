import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { runInNewContext } from "node:vm";
import type { StorySource } from "../src/shared.ts";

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

function detectReel(pathname: string, otherPlayer = false, inDialog = false) {
  const bounds = { left: 0, top: 0, right: 360, bottom: 640 };
  const player = {
    tagName: "VIDEO",
    currentSrc: `blob:${origin}/fixture`,
    getBoundingClientRect: () => bounds,
    getAttribute: () => null,
    querySelectorAll: () => [],
    closest: () => null,
    videoWidth: 360,
    videoHeight: 640,
  };
  const secondPlayer = {
    ...player,
    getBoundingClientRect: () => ({ left: 0, top: 800, right: 360, bottom: 1440 }),
  };
  const scope = {
    querySelectorAll: () => otherPlayer ? [player, secondPlayer] : [player],
    getBoundingClientRect: () => bounds,
    parentElement: null,
  };
  const context = {
    window: { get top() { return this; } },
    location: { origin, pathname, href: origin + pathname },
    document: {
      documentElement: { clientWidth: 360, clientHeight: 760 },
      querySelector: () => scope,
      querySelectorAll: (selector: string) => {
        if (selector === 'script[type="application/json"]') {
          return [{ textContent: JSON.stringify({ ...videoMetadata("101", firstVideo), code: "AbC123" }) }];
        }
        return selector.startsWith('[role="dialog"]') && inDialog ? [scope] : [];
      },
      elementsFromPoint: () => [player],
    },
    getComputedStyle: () => ({ visibility: "visible", display: "block", opacity: "1" }),
    XMLHttpRequest: class { send() {} },
    URL,
  };
  return runInNewContext(`${bootstrap}\n${detector}\nwindow.__instaRushDetect("test");`, context);
}

test("the detector uses the reel permalink only with one player and no visible dialog", () => {
  for (const pathname of ["/reel/AbC123/", "/some.user/reel/AbC123/"]) {
    const payload = detectReel(pathname);
    assert.equal(payload.status, "ready", pathname);
    assert.equal(payload.url, firstVideo, pathname);
    assert.equal(detectReel(pathname, true).status, "stream", pathname);
    assert.equal(detectReel(pathname, false, true).status, "stream", pathname);
  }
});
