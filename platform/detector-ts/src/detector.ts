import { cdnUrl, progressiveUrl, type HighlightDiagnostics } from "./shared.ts";
import { activeSegmentInfo } from "./story-registry.ts";
import { highlightIdFromPath } from "./story-route.ts";

/**
 * Detector DOM bajo demanda, en dos fases:
 * 1) Barata sobre todos los img/video: exclusiones, tamaño natural o vídeo,
 *    rectángulo inicial contra el viewport, URL CDN válida y puntuación.
 * 2) Cara solo para los mejores candidatos: computed styles de ancestros,
 *    clipping completo y elementsFromPoint (backdrop).
 * Al pulsarse «Detectar» se reconfirma siempre en fresco; nada se cachea
 * entre navegaciones.
 */

interface Rect {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

interface Preliminary {
  element: HTMLImageElement | HTMLVideoElement;
  video: boolean;
  score: number;
  url: string | null;
  initialRect: Rect;
}

interface Candidate {
  element: HTMLImageElement | HTMLVideoElement;
  video: boolean;
  rect: Rect;
  score: number;
  url: string | null;
  width: number;
  height: number;
}

interface Rejections {
  clipped: number;
  covered: number;
}

const page = location.href;
const viewport: Rect = {
  left: 0,
  top: 0,
  right: document.documentElement.clientWidth,
  bottom: document.documentElement.clientHeight,
};

function area(rect: Rect): number {
  return Math.max(0, rect.right - rect.left) * Math.max(0, rect.bottom - rect.top);
}

function intersectViewport(bounds: DOMRect): Rect {
  return {
    left: Math.max(viewport.left, bounds.left),
    top: Math.max(viewport.top, bounds.top),
    right: Math.min(viewport.right, bounds.right),
    bottom: Math.min(viewport.bottom, bounds.bottom),
  };
}

/** Fase cara: visibilidad real con clipping por ancestros con overflow. */
function visibleRect(element: Element): Rect | null {
  const bounds = element.getBoundingClientRect();
  const rect = intersectViewport(bounds);
  for (let ancestor: Element | null = element; ancestor && area(rect) > 0; ancestor = ancestor.parentElement) {
    const style = getComputedStyle(ancestor);
    if (style.visibility !== "visible" || style.display === "none" || Number(style.opacity) === 0) {
      return null;
    }
    if (ancestor === element || ancestor === document.body || ancestor === document.documentElement) continue;
    const clip = ancestor.getBoundingClientRect();
    if (style.overflowX !== "visible") {
      rect.left = Math.max(rect.left, clip.left);
      rect.right = Math.min(rect.right, clip.right);
    }
    if (style.overflowY !== "visible") {
      rect.top = Math.max(rect.top, clip.top);
      rect.bottom = Math.min(rect.bottom, clip.bottom);
    }
  }
  return area(rect) > 0 ? rect : null;
}

function mediaUrl(element: HTMLImageElement | HTMLVideoElement): string | null {
  if (element.tagName === "VIDEO") {
    const video = element as HTMLVideoElement;
    const direct = progressiveUrl(video.currentSrc, page) ?? progressiveUrl(video.getAttribute("src"), page);
    if (direct) return direct;
    for (const source of Array.from(video.querySelectorAll("source[src]"))) {
      const found = progressiveUrl(source.getAttribute("src"), page);
      if (found) return found;
    }
    return null;
  }
  const image = element as HTMLImageElement;
  const current = cdnUrl(image.currentSrc, page);
  if (current) return current.href;
  const fromAttr = cdnUrl(image.getAttribute("src"), page);
  if (fromAttr) return fromAttr.href;
  const entries = (image.getAttribute("srcset") ?? "").split(/,\s*(?=https:\/\/)/);
  for (const entry of entries) {
    const found = cdnUrl(entry.trim().split(/\s+/)[0], page);
    if (found) return found.href;
  }
  return null;
}

function visibleAboveBackdrop(element: Element, rect: Rect): boolean {
  const fractions: ReadonlyArray<readonly [number, number]> = [
    [0.5, 0.5],
    [0.3, 0.3],
    [0.7, 0.3],
    [0.3, 0.7],
    [0.7, 0.7],
  ];
  return fractions.some(([x, y]) => {
    const stack = document.elementsFromPoint(
      rect.left + (rect.right - rect.left) * x,
      rect.top + (rect.bottom - rect.top) * y,
    );
    for (const hit of stack) {
      if (element === hit || element.contains(hit)) return true;
      if (hit.matches("img, video, canvas, iframe")) return false;
      if (!hit.contains(element)) {
        const style = getComputedStyle(hit);
        if (
          style.backgroundImage !== "none" ||
          (style.backgroundColor.startsWith("rgb(") && Number(style.opacity) === 1)
        ) {
          return false;
        }
      }
    }
    return false;
  });
}

function preliminary(element: HTMLImageElement | HTMLVideoElement): Preliminary | null {
  if (element.closest("nav, header, footer, aside, [inert]")) return null;
  const video = element.tagName === "VIDEO";
  if (!video && !(element as HTMLImageElement).naturalWidth) return null;
  const rect = intersectViewport(element.getBoundingClientRect());
  if (rect.right - rect.left < 110 || rect.bottom - rect.top < 110) return null;
  const url = mediaUrl(element);
  // Un vídeo sin URL aún puede resolverse vía el registro de stories.
  if (!video && !url) return null;
  const midX = (rect.left + rect.right) / 2;
  const midY = (rect.top + rect.bottom) / 2;
  const distance = Math.hypot(midX / Math.max(1, viewport.right) - 0.5, midY / Math.max(1, viewport.bottom) - 0.5);
  const score = area(rect) / (1 + distance * 3);
  return { element, video, score, url, initialRect: rect };
}

function confirm(pre: Preliminary, rejections?: Rejections): Candidate | null {
  const rect = visibleRect(pre.element);
  if (!rect || rect.right - rect.left < 110 || rect.bottom - rect.top < 110) {
    if (rejections) rejections.clipped++;
    return null;
  }
  if (!visibleAboveBackdrop(pre.element, rect)) {
    if (rejections) rejections.covered++;
    return null;
  }
  const isVideo = pre.video;
  return {
    element: pre.element,
    video: isVideo,
    rect,
    score: pre.score,
    url: pre.url,
    width: isVideo ? (pre.element as HTMLVideoElement).videoWidth : (pre.element as HTMLImageElement).naturalWidth,
    height: isVideo
      ? (pre.element as HTMLVideoElement).videoHeight
      : (pre.element as HTMLImageElement).naturalHeight,
  };
}

function viewportDiagnostics(
  elements: Array<HTMLImageElement | HTMLVideoElement>,
  prelims: Preliminary[],
  selected: Candidate | undefined,
  attempts: number,
  rejections: Rejections,
) {
  const videos = elements.filter((element): element is HTMLVideoElement => element.tagName === "VIDEO");
  const video = selected?.video
    ? (selected.element as HTMLVideoElement)
    : ((prelims.find((item) => item.video)?.element as HTMLVideoElement | undefined) ?? videos[0]);
  const src = video?.currentSrc || video?.getAttribute("src") || video?.querySelector("source[src]")?.getAttribute("src");
  const bounds = video?.getBoundingClientRect();
  const visual = window.visualViewport;
  const scroller = document.scrollingElement;
  const highlight: HighlightDiagnostics | undefined = selected?.video && !selected.url ? {} : undefined;
  return {
    elements: elements.length,
    videos: videos.length,
    preliminary: prelims.length,
    attempts,
    ...rejections,
    clientWidth: viewport.right,
    clientHeight: viewport.bottom,
    visualWidth: visual?.width,
    visualHeight: visual?.height,
    scale: visual?.scale,
    offsetLeft: visual?.offsetLeft,
    offsetTop: visual?.offsetTop,
    scrollTop: scroller?.scrollTop,
    scrollHeight: scroller?.scrollHeight,
    videoTop: bounds?.top,
    videoHeight: bounds?.height,
    readyState: video?.readyState,
    muted: video?.muted,
    source: src?.startsWith("blob:") ? "blob" : src?.startsWith("https:") ? "https" : src ? "other" : "none",
    selectedKind: selected ? (selected.video ? "video" : "image") : "none",
    highlight,
  };
}

/** Detection payload, optionally with passive diagnostics requested by a debug build. */
export type DetectPayload = { diagnostics?: ReturnType<typeof viewportDiagnostics> } & (
  | { page: string; status: "login" | "empty" | "stream" | "unsupported_stream" }
  | {
      page: string;
      status: "ready";
      kind: "video" | "image";
      url: string;
      audioUrl?: string;
      width: number;
      height: number;
      region: { left: number; top: number; right: number; bottom: number };
    }
);

export function loginFormVisible(): boolean {
  const passwords = Array.from(document.querySelectorAll('input[type="password"]')) as HTMLInputElement[];
  return passwords.some((input) => visibleRect(input) !== null);
}

export function detectVisible(
  includeDiagnostics = false,
  onSelection?: (element: HTMLImageElement | HTMLVideoElement) => void,
): DetectPayload {
  if (loginFormVisible()) {
    return { page, status: "login" };
  }

  // Un modal tiene precedencia sobre la página de detrás. Las stories
  // pueden vivir fuera de <main>.
  const dialogs = Array.from(document.querySelectorAll('[role="dialog"], dialog[open]')).filter(
    (el) => visibleRect(el) !== null,
  );
  const shortHighlight = location.pathname.startsWith("/s/") && !!highlightIdFromPath(location.pathname);
  const scope: Element =
    dialogs[dialogs.length - 1] ??
    (shortHighlight || location.pathname.startsWith("/stories/")
      ? document.body
      : (document.querySelector("main, [role=main]") ?? document.body));

  const elements = Array.from(scope.querySelectorAll("img, video")) as Array<
    HTMLImageElement | HTMLVideoElement
  >;
  const prelims = elements
    .map(preliminary)
    .filter((p): p is Preliminary => p !== null)
    .sort((a, b) => b.score - a.score);

  // Fase cara en orden de puntuación preliminar hasta reunir 6 confirmados
  // (con un tope de intentos): un candidato oculto/recortado en las primeras
  // posiciones no debe expulsar al visible real, como ocurría en v0.2.0 al
  // confirmar todos. Se mantiene acotado para no pagar la fase cara en
  // páginas con cientos de elementos.
  const candidates: Candidate[] = [];
  const rejections = includeDiagnostics ? { clipped: 0, covered: 0 } : undefined;
  let attempts = 0;
  for (const pre of prelims) {
    if (candidates.length >= 6 || attempts >= 24) break;
    attempts++;
    const confirmed = confirm(pre, rejections);
    if (confirmed) candidates.push(confirmed);
  }
  candidates.sort((a, b) => b.score - a.score);

  let selected = candidates[0];
  if (!selected) {
    const diagnostics = rejections && viewportDiagnostics(elements, prelims, undefined, attempts, rejections);
    return { page, status: "empty", diagnostics };
  }

  // Un vídeo puede tener una imagen detrás: no confundir el póster con el archivo.
  if (!selected.video) {
    const image = selected;
    const video = candidates.find((item) => {
      if (!item.video || item.score < image.score * 0.5) return false;
      const overlap: Rect = {
        left: Math.max(item.rect.left, image.rect.left),
        top: Math.max(item.rect.top, image.rect.top),
        right: Math.min(item.rect.right, image.rect.right),
        bottom: Math.min(item.rect.bottom, image.rect.bottom),
      };
      return area(overlap) >= area(item.rect) * 0.8;
    });
    if (video) selected = video;
  }

  // A short link can render a landing page before Instagram mounts the viewer.
  if (shortHighlight && (activeSegmentInfo(selected.element, true)?.index ?? -1) < 0) {
    const diagnostics = rejections && viewportDiagnostics(elements, prelims, undefined, attempts, rejections);
    return { page, status: "empty", diagnostics };
  }

  const diagnostics = rejections && viewportDiagnostics(elements, prelims, selected, attempts, rejections);
  onSelection?.(selected.element);
  const onlyVisibleVideo = candidates.filter((item) => item.video).length === 1;
  // Count every video in scope for the permalink fallback, including players
  // excluded by ranking or clipping. A modal can display a different item.
  const allowReelPermalink = dialogs.length === 0 &&
    elements.every((element) => element.tagName !== "VIDEO" || element === selected.element);
  const resolvedVideo =
    !selected.url && selected.video && typeof window.__instaRushStoryVideo === "function"
      ? window.__instaRushStoryVideo(
        selected.element as HTMLVideoElement, onlyVisibleVideo, allowReelPermalink, diagnostics?.highlight,
      )
      : null;
  const url = selected.url ?? resolvedVideo?.url;
  if (!url) {
    return { page, status: resolvedVideo?.unsupported ? "unsupported_stream" : "stream", diagnostics };
  }
  return {
    page,
    status: "ready",
    kind: selected.video ? "video" : "image",
    url,
    audioUrl: resolvedVideo?.audioUrl,
    width: resolvedVideo ? resolvedVideo.width ?? 0 : selected.width,
    height: resolvedVideo ? resolvedVideo.height ?? 0 : selected.height,
    region: {
      left: selected.rect.left / Math.max(1, viewport.right),
      top: selected.rect.top / Math.max(1, viewport.bottom),
      right: selected.rect.right / Math.max(1, viewport.right),
      bottom: selected.rect.bottom / Math.max(1, viewport.bottom),
    },
    diagnostics,
  };
}
