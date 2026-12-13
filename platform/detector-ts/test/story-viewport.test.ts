import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { runInNewContext } from "node:vm";

const bootstrap = readFileSync(new URL("../../../src/main/assets/detector-bootstrap.js", import.meta.url), "utf8");

function fixture(pathname: string, collapsed = true, position = "fixed") {
  let viewportHeight = 740;
  let mutation: (() => void) | null = null;
  let frame: (() => void) | null = null;
  let resize: (() => void) | null = null;
  function rect(top: number, height: number) {
    return { top, left: 0, width: 436, height, right: 436 };
  }
  class Root {
    parentElement = null;
    isConnected = true;
    inlineHeight = "";
    priority = "";
    style = {
      getPropertyValue: () => this.inlineHeight,
      getPropertyPriority: () => this.priority,
      setProperty: (_: string, value: string, priority: string) => {
        this.inlineHeight = value;
        this.priority = priority;
      },
    };
    get childElementCount() { return this.children.length; }
    getBoundingClientRect() {
      const height = this.inlineHeight.endsWith("px")
        ? Number.parseFloat(this.inlineHeight)
        : (collapsed ? 0 : viewportHeight);
      return rect(0, height);
    }
    children = [{
      getBoundingClientRect: () => rect((this.getBoundingClientRect().height - viewportHeight) / 2, viewportHeight),
      querySelector: () => ({}),
    }];
  }
  let root = new Root();
  const location = { origin: "https://www.instagram.com", pathname };
  const window: {
    readonly top: object;
    readonly innerHeight: number;
    innerWidth: number;
    __instaRushUpdateStoryViewport?: () => void;
  } = {
    get top() { return this; },
    get innerHeight() { return viewportHeight; },
    innerWidth: 436,
  };
  Object.assign(window, {
    requestAnimationFrame(callback: () => void) { frame = callback; return 1; },
    cancelAnimationFrame() { frame = null; },
    addEventListener(type: string, callback: () => void) { if (type === "resize") resize = callback; },
    removeEventListener(type: string) { if (type === "resize") resize = null; },
  });
  runInNewContext(bootstrap, {
    window,
    location,
    atob,
    document: { elementsFromPoint: () => [{ parentElement: root }] },
    HTMLElement: Root,
    MutationObserver: class {
      constructor(private readonly callback: () => void) {}
      observe() { mutation = this.callback; }
      disconnect() { mutation = null; }
    },
    getComputedStyle: () => ({ position, display: "flex", flexDirection: "column", justifyContent: "center" }),
    XMLHttpRequest: class { send() {} },
  });
  function paint() {
    const update = frame;
    frame = null;
    update?.();
  }
  return {
    paint,
    top: () => root.children[0].getBoundingClientRect().top,
    height: () => root.inlineHeight,
    navigate(path: string) { location.pathname = path; window.__instaRushUpdateStoryViewport?.(); paint(); },
    resize(height: number) { viewportHeight = height; resize?.(); paint(); },
    replaceViewer() { root.isConnected = false; root = new Root(); mutation?.(); paint(); },
    setInlineHeight(height: string, valuePriority = "") { root.style.setProperty("height", height, valuePriority); },
    priority: () => root.priority,
  };
}

test("fits the collapsed story or highlight and follows WebView resizes", () => {
  for (const path of ["/stories/some.user/123/", "/stories/highlights/456/", "/s/aGlnaGxpZ2h0OjQ1Ng%3D%3D/"]) {
    const page = fixture(path);
    assert.equal(page.top(), -370);
    page.paint();
    assert.equal(page.top(), 0);
    assert.equal(page.height(), "740px");
    page.resize(500);
    assert.equal(page.top(), 0);
    assert.equal(page.height(), "500px");
  }
});

test("starts on in-page navigation, handles a new viewer, and restores height on exit", () => {
  const page = fixture("/");
  page.paint();
  assert.equal(page.height(), "");
  page.navigate("/stories/some.user/");
  assert.equal(page.height(), "740px");
  page.replaceViewer();
  assert.equal(page.top(), 0);
  page.navigate("/some.user/");
  assert.equal(page.height(), "");
  page.resize(600);
  assert.equal(page.height(), "");
});

test("leaves normal viewers and non-story routes alone", () => {
  for (const page of [
    fixture("/stories/some.user/123/", false),
    fixture("/stories/some.user/123/", true, "absolute"),
    fixture("/stories/highlights/"),
    fixture("/s/AbC123/"),
    fixture("/reel/ABC/"),
  ]) {
    page.paint();
    assert.equal(page.height(), "");
  }
});

test("restores the original inline height unless the page has replaced it", () => {
  const page = fixture("/stories/some.user/");
  page.setInlineHeight("100dvh", "important");
  page.paint();
  assert.equal(page.height(), "740px");
  page.navigate("/");
  assert.equal(page.height(), "100dvh");
  assert.equal(page.priority(), "important");
  page.navigate("/stories/some.user/");
  page.setInlineHeight("600px");
  page.navigate("/");
  assert.equal(page.height(), "600px");
});
