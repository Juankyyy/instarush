const STORY_VIEWER = /^\/stories\/(?:highlights\/\d+|(?!highlights(?:\/|$))[A-Za-z0-9_.]{1,30}(?:\/\d+)?)\/?$/;
const TOLERANCE = 2;

interface HeightOverride {
  element: HTMLElement;
  originalHeight: string;
  originalPriority: string;
  appliedHeight: string;
}

declare global {
  interface Window {
    __instaRushUpdateStoryViewport?: () => void;
  }
}

function near(a: number, b: number): boolean {
  return Math.abs(a - b) <= TOLERANCE;
}

function findCollapsedViewer(width: number, height: number): HTMLElement | null {
  const examined = new Set<Element>();
  // The lower half of the collapsed viewer still intersects this point.
  const hits = document.elementsFromPoint(width / 2, height / 4);
  for (const hit of hits) {
    for (let element: Element | null = hit; element && !examined.has(element); element = element.parentElement) {
      examined.add(element);
      if (!(element instanceof HTMLElement)) continue;
      const rect = element.getBoundingClientRect();
      if (rect.height > 1 || !near(rect.top, 0) || !near(rect.left, 0) || !near(rect.width, width)) continue;
      const style = getComputedStyle(element);
      if (style.position !== "fixed" || style.display !== "flex" ||
        style.flexDirection !== "column" || style.justifyContent !== "center") continue;
      const inlineHeight = element.style.getPropertyValue("height");
      if (inlineHeight && inlineHeight !== "100dvh") continue;

      const overflowingViewer = Array.from(element.children).some((child) => {
        const bounds = child.getBoundingClientRect();
        return near(bounds.height, height) && near(bounds.top, -bounds.height / 2) &&
          bounds.left <= width / 2 && bounds.right >= width / 2 &&
          child.querySelector("video, img") !== null;
      });
      if (overflowingViewer) return element;
    }
  }
  return null;
}

/** Work around a zero-height 100dvh story overlay in embedded WebView. */
export function installStoryViewportFix(): void {
  if (window !== window.top || !/^https:\/\/(?:www\.)?instagram\.com$/.test(location.origin)) return;
  if (window.__instaRushUpdateStoryViewport) return;

  let override: HeightOverride | null = null;
  let observer: MutationObserver | null = null;
  let frame: number | null = null;

  function ownsHeight(current: HeightOverride): boolean {
    const style = current.element.style;
    return style.getPropertyValue("height") === current.appliedHeight &&
      style.getPropertyPriority("height") === "important";
  }

  function restoreHeight(): void {
    if (!override) return;
    if (ownsHeight(override)) {
      override.element.style.setProperty("height", override.originalHeight, override.originalPriority);
    }
    override = null;
  }

  function reconcile(): void {
    frame = null;
    if (!STORY_VIEWER.test(location.pathname)) {
      update();
      return;
    }
    if (window.innerWidth <= 1 || window.innerHeight <= 1) return;
    const height = `${window.innerHeight}px`;
    if (override) {
      const element = override.element;
      if (element.isConnected && element.childElementCount > 0 &&
        near(element.getBoundingClientRect().width, window.innerWidth) && ownsHeight(override)) {
        if (override.appliedHeight !== height) {
          override.element.style.setProperty("height", height, "important");
          override.appliedHeight = height;
        }
        return;
      }
      restoreHeight();
    }
    const element = findCollapsedViewer(window.innerWidth, window.innerHeight);
    if (!element) return;
    override = {
      element,
      originalHeight: element.style.getPropertyValue("height"),
      originalPriority: element.style.getPropertyPriority("height"),
      appliedHeight: height,
    };
    element.style.setProperty("height", height, "important");
  }

  function schedule(): void {
    if (frame === null) frame = window.requestAnimationFrame(reconcile);
  }

  function update(): void {
    if (STORY_VIEWER.test(location.pathname)) {
      if (!observer) {
        observer = new MutationObserver(schedule);
        observer.observe(document, { subtree: true, childList: true, attributes: true, attributeFilter: ["style", "class"] });
        window.addEventListener("resize", schedule);
        window.addEventListener("load", schedule);
      }
      schedule();
    } else if (observer) {
      observer.disconnect();
      observer = null;
      window.removeEventListener("resize", schedule);
      window.removeEventListener("load", schedule);
      if (frame !== null) window.cancelAnimationFrame(frame);
      frame = null;
      restoreHeight();
    }
  }

  window.__instaRushUpdateStoryViewport = update;
  update();
}
