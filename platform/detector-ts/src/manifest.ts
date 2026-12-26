import { mediaDimensions, progressiveUrl, type StorySource } from "./shared.ts";

/**
 * Parser DASH: solo MP4 estático de un periodo, sin cifrado, sin
 * SegmentTemplate/SegmentList, sin Initialization@sourceURL y sin
 * presentationTimeOffset distinto de cero. Elige el vídeo AVC/HEVC de mayor
 * ancho y el audio MP4/AAC de mayor bandwidth. Devuelve null si no convertible.
 *
 * [parseXml] es inyectable para poder testear fuera del WebView; por defecto
 * se usa el DOMParser de la página.
 */
export function mp4Tracks(
  manifest: string,
  parseXml: (source: string) => Document = (source) =>
    new DOMParser().parseFromString(source, "application/xml"),
): StorySource | null {
  const mpd = parseXml(manifest).documentElement;
  if (
    mpd.localName !== "MPD" ||
    mpd.getAttribute("type") === "dynamic" ||
    mpd.querySelectorAll("Period").length !== 1 ||
    mpd.querySelector("ContentProtection, SegmentTemplate, SegmentList, Initialization[sourceURL]") ||
    Array.from(mpd.querySelectorAll("[presentationTimeOffset]")).some(
      (node) => Number(node.getAttribute("presentationTimeOffset")) !== 0,
    )
  ) {
    return null;
  }

  let video: { url: string; width: number; height: number } | null = null;
  let audio: { url: string; bandwidth: number } | null = null;
  let hasAudio = Array.from(mpd.querySelectorAll("AdaptationSet")).some(
    (set) =>
      set.getAttribute("contentType") === "audio" ||
      (set.getAttribute("mimeType") ?? "").startsWith("audio/"),
  );

  for (const representation of Array.from(mpd.querySelectorAll("AdaptationSet > Representation"))) {
    const set = representation.parentElement;
    // Como en v0.2.0: cadena vacía en la Representation cuenta como ausente
    // y se cae a los valores del AdaptationSet.
    const mime = representation.getAttribute("mimeType") || set?.getAttribute("mimeType") || "";
    const codec = representation.getAttribute("codecs") || set?.getAttribute("codecs") || "";
    hasAudio = hasAudio || mime.startsWith("audio/");
    const base = Array.from(representation.children).find((node) => node.localName === "BaseURL");
    const url = base ? progressiveUrl(base.textContent?.trim()) : null;
    if (!url) continue;
    if (mime === "video/mp4" && /^(avc[13]|hev1|hvc1)(\.|$)/i.test(codec)) {
      const width = Number(representation.getAttribute("width") || set?.getAttribute("width")) || 0;
      const height = Number(representation.getAttribute("height") || set?.getAttribute("height")) || 0;
      if (!video || width > video.width) video = { url, width, height };
    }
    if (mime === "audio/mp4" && /^mp4a(\.|$)/i.test(codec)) {
      const bandwidth = Number(representation.getAttribute("bandwidth")) || 0;
      if (!audio || bandwidth > audio.bandwidth) audio = { url, bandwidth };
    }
  }

  if (!video || (hasAudio && !audio) || (audio && video.url === audio.url)) return null;
  return { url: video.url, audioUrl: audio?.url, ...mediaDimensions(video.width, video.height) };
}
