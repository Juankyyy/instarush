import { detectVisible, loginFormVisible } from "./detector.ts";
import { activeSegmentInfo, permalinkSlideIndex, timestampShortcode, type QuickShareRegistry } from "./story-registry.ts";
import {
  MAX_PROFILE_HIGHLIGHTS, POST_ROUTE, STORY_ROUTE, sharedSlideIndex,
  type ShareAsset, type ShareHighlight, type SharePost,
} from "./share-metadata.ts";
import { mediaDimensions, mediaId, progressiveUrl } from "./shared.ts";
import { highlightIdFromPath } from "./story-route.ts";

type Selection = { asset: ShareAsset; element: HTMLImageElement | HTMLVideoElement };
const ARTICLE = "article, [role=article]";
const DIALOG = '[role="dialog"], dialog[open]';
const SHORTCODE_DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
type Kind = "post" | "reel" | "story" | "highlight" | "carousel" | "stories" | "highlightCollection";
type ShareResolution =
  | { status: "pending" | "login" | "unsupported" }
  | { status: "media"; kind: Kind; selectedIndex: number; items: ShareAsset[]; incomplete: boolean }
  | {
    status: "profile"; username: string; avatar: ShareAsset | null; posts: SharePost[];
    canLoadMore: boolean; highlights: ShareHighlight[];
  };

function originUrl(value: string): URL | undefined {
  try {
    const url = new URL(value, location.href);
    if (url.origin === location.origin && !url.username && !url.password) return url;
  } catch {
    return undefined;
  }
}

function pathOwner(path: string): string | undefined {
  return /^\/([A-Za-z0-9_.]{1,30})\/?$/.exec(path)?.[1].toLowerCase();
}

function visibleSelection(): Selection | undefined {
  let element: Selection["element"] | undefined;
  const payload = detectVisible(false, selected => { element = selected; });
  if (!element || payload.status !== "ready") return undefined;
  const poster = element.tagName === "VIDEO" ? (element as HTMLVideoElement).poster : payload.url;
  return {
    element,
    asset: {
      id: "visible", kind: payload.kind, url: payload.url, audioUrl: payload.audioUrl,
      previewUrl: progressiveUrl(poster, location.href) ?? undefined,
      ...mediaDimensions(payload.width, payload.height),
    },
  };
}

function media(kind: Kind, items: (ShareAsset | undefined)[], selectedIndex = 0, partial = false): ShareResolution {
  const slots = items.map<ShareAsset>((asset, index) => asset ?? { id: `missing-${index}`, kind: "image" });
  return {
    status: "media", kind, selectedIndex,
    items: slots,
    incomplete: partial || items.some(asset => !asset?.url),
  };
}

function pageMetadata() {
  const canonical = document.querySelector<HTMLLinkElement>('link[rel="canonical"]')?.href;
  const meta = (property: string) => document.querySelector<HTMLMetaElement>(`meta[property="${property}"]`)?.content;
  const videoTags = [meta("og:video:secure_url"), meta("og:video"), meta("og:video:url")];
  const mime = meta("og:video:type")?.split(";", 1)[0].trim().toLowerCase();
  const video = videoTags.map(tag => progressiveUrl(tag, location.href)).find(url => url && (mime
    ? /^video\/(?:mp4|webm|quicktime)$/.test(mime)
    : /\.(?:mp4|webm|mov)$/i.test(new URL(url).pathname)));
  return {
    canonical: canonical ? originUrl(canonical) : undefined,
    image: progressiveUrl(meta("og:image"), location.href) ?? undefined,
    video: video ?? undefined,
    videoPage: videoTags.some(Boolean) || !!mime?.startsWith("video/") || /^video(?:\.|$)/i.test(meta("og:type") ?? ""),
  };
}

/** Instagram's public permalink code is the numeric media ID in base 64. */
function reelMediaId(code: string): string | undefined {
  if (!/^[B-Za-z0-9_-][A-Za-z0-9_-]{0,10}$/.test(code)) return undefined;
  let id = 0n;
  for (const character of code) {
    id = id * 64n + BigInt(SHORTCODE_DIGITS.indexOf(character));
  }
  return id.toString();
}

function publication(target: URL, route: RegExpMatchArray, registry?: QuickShareRegistry): ShareResolution {
  const [, , routeType, code] = route;
  const kind = routeType === "p" ? "post" : "reel";
  const post = registry?.metadata.publication(code);
  if (post === null) return { status: "unsupported" };
  const index = sharedSlideIndex(target.search) ?? sharedSlideIndex(location.search);
  if (post?.carousel && post.ids.length < 2) return { status: "pending" };
  if (post?.carousel) {
    const items = post.ids.map(id => registry?.metadata.asset(id) ?? undefined);
    const selectedIndex = index ?? 0;
    if (selectedIndex >= items.length) return { status: "unsupported" };
    if (!items[selectedIndex]?.url) {
      const current = visibleSelection();
      const article = current?.element.closest(ARTICLE);
      if (current && article && timestampShortcode(article) === code &&
        permalinkSlideIndex(article, current.element, items.length) === selectedIndex &&
        (!items[selectedIndex] || items[selectedIndex]?.kind === current.asset.kind)) {
        items[selectedIndex] = { ...current.asset, id: post.ids[selectedIndex] };
      }
    }
    return media("carousel", items, selectedIndex);
  }
  const asset = post?.ids[0] ? registry?.metadata.asset(post.ids[0]) : undefined;
  if (index !== undefined && index > 0) return { status: "pending" };
  if (asset?.url && (kind !== "reel" || asset.kind === "video")) return media(kind, [asset]);

  const current = visibleSelection();
  const article = current?.element.closest(ARTICLE);
  const dialog = current?.element.closest(DIALOG);
  // Do not turn a carousel's visible slide or a video poster into a standalone photo.
  if (current?.element.closest('ul li, [role="presentation"] li') ||
    (article ?? dialog)?.querySelector('button[aria-current="step"]')) return { status: "pending" };

  const page = pageMetadata();
  const canonicalCode = page.canonical?.pathname.match(POST_ROUTE)?.[3];
  const canonicalMatch = canonicalCode === code;
  const articleCode = article && timestampShortcode(article);
  if (articleCode && articleCode !== code) return { status: "pending" };
  const playerId = mediaId(current?.element.closest("[data-media-id]")?.getAttribute("data-media-id"));
  if (playerId && asset && playerId !== asset.id) return { status: "pending" };
  if (canonicalMatch && page.video && asset?.kind !== "image" &&
    (!dialog || samePreview(page.image, current?.asset.previewUrl))) {
    return media(kind, [{ id: asset?.id ?? code, kind: "video", url: page.video, previewUrl: page.image }]);
  }
  if (!current || (asset && current.asset.kind !== asset.kind)) return { status: "pending" };
  if (current.asset.kind === "video") {
    const matchesAsset = !!asset && (playerId === asset.id || samePreview(asset.previewUrl, current.asset.previewUrl));
    const matchesPage = canonicalMatch &&
      (samePreview(page.video, current.asset.url) || samePreview(page.image, current.asset.previewUrl));
    // The reel player or the exact source can identify the permalink even
    // when the page lacks an article timestamp and a usable cover.
    const reelId = kind === "reel" ? reelMediaId(code) : undefined;
    const reelSource = reelId ? registry?.metadata.asset(reelId) : undefined;
    const players = document.querySelectorAll("video");
    const matchesReel = reelId && !dialog && (!page.canonical || canonicalMatch) &&
      players.length === 1 && players[0] === current.element &&
      (!playerId || playerId === reelId) && (!asset || asset.id === reelId) &&
      (playerId === reelId || reelSource?.kind === "video" && reelSource.url === current.asset.url &&
        reelSource.audioUrl === current.asset.audioUrl);
    if (matchesAsset || matchesPage || matchesReel ||
      articleCode === code && (!dialog || article?.closest(DIALOG) === dialog)) {
      return media(kind, [{ ...current.asset, id: asset?.id ?? code }]);
    }
  } else if (!dialog && kind !== "reel" && !page.videoPage && !article?.querySelector("video") &&
    (articleCode === code || canonicalMatch && samePreview(page.image, current.asset.url))) {
    return media(kind, [current.asset]);
  }
  return { status: "pending" };
}

function oneList(pool: string[][] | null | undefined): string[] | undefined {
  return pool?.length === 1 ? pool[0] : undefined;
}

function samePreview(raw: string | undefined, preview: string | undefined): boolean {
  const a = progressiveUrl(raw);
  const b = progressiveUrl(preview);
  return !!a && !!b && new URL(a).pathname === new URL(b).pathname;
}

/** Resolve competing snapshots against the active slot without changing their order. */
export function activeStoryOrder(
  pool: string[][],
  position: { count: number; index: number },
  active: Pick<ShareAsset, "kind" | "previewUrl"> & { id?: string },
  assetFor: (id: string) => ShareAsset | undefined,
): string[] | undefined {
  const matches = pool.filter(order => {
    const id = order[position.index];
    if (order.length !== position.count || !id || (active.id && active.id !== id)) return false;
    const asset = assetFor(id);
    if (!asset) return true;
    if (asset.kind !== active.kind) return false;
    return !asset.previewUrl || !active.previewUrl || samePreview(asset.previewUrl, active.previewUrl) ||
      samePreview(asset.url, active.previewUrl);
  });
  return matches.length === 1 ? matches[0] : undefined;
}

/** Route-local network lists also need direct evidence tying an item to the viewer. */
export function confirmedHighlightOrder(
  pool: string[][],
  position: { count: number; index: number },
  active: Pick<ShareAsset, "kind" | "previewUrl"> & { id?: string },
  assetFor: (id: string) => ShareAsset | undefined,
): string[] | undefined {
  const order = activeStoryOrder(pool, position, active, assetFor);
  const id = order?.[position.index];
  if (!id) return undefined;
  const asset = assetFor(id);
  if (active.id === id || samePreview(asset?.previewUrl, active.previewUrl) ||
    samePreview(asset?.url, active.previewUrl)) return order;
}

function matchesRequestedStory(
  current: ShareAsset, owner: string, requestedId: string, record?: ShareAsset,
): boolean {
  const page = pageMetadata();
  const canonicalRoute = page.canonical?.pathname.match(STORY_ROUTE);
  const canonicalId = mediaId(page.canonical?.searchParams.get("story_media_id")) ?? canonicalRoute?.[2];
  const canonicalOwner = canonicalRoute?.[1].toLowerCase();
  if (canonicalOwner && (canonicalOwner !== owner || canonicalId && canonicalId !== requestedId)) return false;
  if (samePreview(record?.previewUrl, current.previewUrl)) return true;
  if (record?.previewUrl && current.previewUrl) return false;
  return canonicalOwner === owner && canonicalId === requestedId &&
    (current.kind === "video"
      ? samePreview(page.video, current.url) || samePreview(page.image, current.previewUrl)
      : !page.videoPage && samePreview(page.image, current.url));
}

function story(
  target: URL, owner: string, routeId: string | undefined, allStories: boolean, registry?: QuickShareRegistry,
): ShareResolution {
  const highlight = owner === "highlights";
  if (highlight && !routeId) return { status: "unsupported" };
  const targetRoute = target.pathname.match(STORY_ROUTE);
  const requestedId = mediaId(target.searchParams.get("story_media_id")) ??
    (!highlight && targetRoute?.[1].toLowerCase() === owner ? targetRoute[2] : undefined) ??
    (target.pathname.startsWith("/s/") ? mediaId(new URLSearchParams(location.search).get("story_media_id")) : null);
  const pool = highlight ? registry?.highlightLists(routeId!) : registry?.storyLists(owner);
  const list = oneList(pool);
  const inCollection = (id: string) => !!pool?.length && pool.every(order => order.includes(id));
  const relevant = (id: string) => highlight
    ? inCollection(id)
    : inCollection(id) || registry?.metadata.owner(id) === owner;
  const known = requestedId && relevant(requestedId) ? registry?.metadata.asset(requestedId) : undefined;
  const kind = highlight ? "highlight" : "story";
  const collectionKind = highlight ? "highlightCollection" : "stories";
  if (!allStories && known?.url) return media(kind, [known]);
  if (!allStories && !requestedId && list?.length === 1) {
    const only = registry?.metadata.asset(list[0]);
    if (only?.url) return media(kind, [only]);
  }
  if (allStories && list) {
    const items = list.map(id => registry?.metadata.asset(id));
    if (items.every(item => item?.url)) return media(collectionKind, items);
  }

  const current = visibleSelection();
  const node = current?.element.closest("[data-story-id], [data-media-id]");
  const domId = mediaId(node?.getAttribute("data-story-id") ?? node?.getAttribute("data-media-id"));
  const itemId = highlight && domId === routeId ? null : domId;
  const segment = current && activeSegmentInfo(current.element, true);
  let order = list;
  if (!order && allStories && current && segment && registry) {
    const active = { ...current.asset, id: itemId ?? undefined };
    const assetFor = (id: string) => registry.metadata.asset(id);
    if (pool) {
      order = activeStoryOrder(pool, segment, active, assetFor);
    } else if (highlight && pool === undefined && routeId) {
      const generic = registry.genericHighlightLists(routeId);
      if (generic) order = confirmedHighlightOrder(generic, segment, active, assetFor);
    }
  }
  const segmentId = segment && order?.length === segment.count && segment.index >= 0 ? order[segment.index] : undefined;
  if (!highlight && !allStories && current && requestedId && !itemId && !segmentId &&
    (!routeId || requestedId === routeId)) {
    const assetFor = (id: string) => registry?.metadata.asset(id);
    // A story viewer can advance while keeping its old URL. Require independent
    // evidence from this item's metadata, not just a matching route.
    const record = assetFor(requestedId);
    const recordOwner = registry?.metadata.owner(requestedId);
    const competing = pool?.some(ids => ids.some(id => id !== requestedId &&
      samePreview(assetFor(id)?.previewUrl, current.asset.previewUrl)));
    if ((!recordOwner || recordOwner === owner) && (!record || record.kind === current.asset.kind) && !competing) {
      // The registry can know the original source by ID without a preview or
      // owner. Only use that evidence on the exact item route, and compare the
      // full signed URL to what the browser detector actually selected.
      if (requestedId === routeId && record?.url && record.url === current.asset.url &&
        record.audioUrl === current.asset.audioUrl) return media(kind, [record]);
      if (matchesRequestedStory(current.asset, owner, requestedId, record)) {
        return media(kind, [{ ...current.asset, id: requestedId }]);
      }
    }
  }
  const identified = itemId ?? segmentId;
  const identifiedAsset = identified ? registry?.metadata.asset(identified) : undefined;
  const posterConflict = identifiedAsset?.previewUrl && current?.asset.previewUrl &&
    !samePreview(identifiedAsset.previewUrl, current.asset.previewUrl) &&
    !samePreview(identifiedAsset.url, current.asset.previewUrl);
  const hasViewer = segment?.index !== undefined && segment.index >= 0;
  const routeIdentity = !highlight && itemId && itemId === routeId;
  const hasIdentity = identified && (routeIdentity || relevant(identified) || segmentId === identified);
  const currentMatches = current && !(itemId && segmentId && itemId !== segmentId) &&
    (!identifiedAsset || identifiedAsset.kind === current.asset.kind) &&
    (!posterConflict || itemId === identified || identifiedAsset?.url === current.asset.url);
  if (allStories && order) {
    const items = order.map(id => {
      const asset = registry?.metadata.asset(id);
      return !asset?.url && currentMatches && hasIdentity && id === identified
        ? { ...current.asset, id } : asset;
    });
    const firstReady = highlight ? items.findIndex(item => item?.url) : 0;
    return media(collectionKind, items, Math.max(0, firstReady));
  }
  if (currentMatches && (requestedId ? hasIdentity && identified === requestedId : hasIdentity || hasViewer)) {
    // An ambiguous collection cannot identify this item using its progress bar alone.
    if (allStories && highlight && pool !== undefined && !hasIdentity) return { status: "pending" };
    const active = identified && identifiedAsset?.url ? identifiedAsset : { ...current.asset, id: identified ?? "active" };
    return media(allStories ? collectionKind : kind, [active], 0, allStories);
  }
  return { status: "pending" };
}

function profile(owner: string, more: boolean, registry?: QuickShareRegistry): ShareResolution {
  const root = document.querySelector("main, [role=main]");
  if (!root) return { status: "pending" };
  if (more) {
    window.scrollTo(0, Math.max(document.documentElement.scrollHeight, document.body.scrollHeight));
  }
  const data = registry?.metadata.profile(owner);
  const avatarImages = new Map<string, HTMLImageElement>();
  for (const image of root.querySelectorAll<HTMLImageElement>("header img")) {
    const url = progressiveUrl(image.currentSrc || image.src, location.href);
    if (url) avatarImages.set(url, image);
  }
  const [avatarUrl, avatarImage] = avatarImages.size === 1 ? [...avatarImages][0] : [];
  const knownAvatar = data?.avatar;
  let avatar: ShareAsset | null = knownAvatar ?? (avatarUrl ? {
    id: owner, kind: "image", url: avatarUrl, previewUrl: avatarUrl,
  } : null);
  if (avatar?.url && !mediaDimensions(avatar.width, avatar.height)) {
    const image = knownAvatar ? avatarImages.get(avatar.url) : avatarImage;
    const dimensions = mediaDimensions(image?.naturalWidth, image?.naturalHeight);
    if (dimensions) avatar = { ...avatar, ...dimensions };
  }
  const posts = new Map<string, SharePost>(data?.posts);
  const metadataHighlights = new Map(
    Array.from(registry?.metadata.profileHighlights(owner) ?? [], highlight => [highlight.id, highlight] as const),
  );
  const highlights = new Map<string, ShareHighlight>();
  for (const anchor of Array.from(root.querySelectorAll<HTMLAnchorElement>("a[href]")).slice(0, 1500)) {
    if (anchor.closest("nav, aside, footer, [role=dialog]")) continue;
    const path = originUrl(anchor.href)?.pathname;
    if (!path) continue;
    const picture = anchor.querySelector("img");
    const highlightId = highlightIdFromPath(path);
    if (highlightId) {
      if (highlights.size < MAX_PROFILE_HIGHLIGHTS && !highlights.has(highlightId) &&
        !anchor.closest("dialog, article, [role=article]")) {
        const known = metadataHighlights.get(highlightId);
        highlights.set(highlightId, {
          id: highlightId,
          title: known?.title || (anchor.textContent?.trim() || anchor.getAttribute("aria-label")?.trim())?.slice(0, 120),
          previewUrl: known?.previewUrl ?? progressiveUrl(picture?.currentSrc || picture?.src, location.href) ?? undefined,
        });
      }
      continue;
    }
    if (posts.size >= 160 || anchor.closest("header")) continue;
    const route = path.match(POST_ROUTE);
    if (!route || !picture || (route[1] && route[1].toLowerCase() !== owner)) continue;
    const [, , type, code] = route;
    const post = registry?.metadata.publication(code);
    const firstId = post?.ids[0];
    const detectedOwner = firstId && registry?.metadata.owner(firstId);
    if (detectedOwner && detectedOwner !== owner) continue;
    const previous = posts.get(code);
    if (previous?.previewUrl) continue;
    posts.set(code, {
      url: previous?.url ?? `/${type === "p" ? "p" : "reel"}/${code}/`,
      previewUrl: progressiveUrl(picture.currentSrc || picture.src, location.href) ?? undefined,
      carousel: previous?.carousel === true || post?.carousel === true,
      video: previous?.video === true || type !== "p" || !!(firstId && registry?.metadata.asset(firstId)?.kind === "video"),
    });
  }
  for (const highlight of metadataHighlights.values()) {
    if (highlights.size >= MAX_PROFILE_HIGHLIGHTS) break;
    if (!highlights.has(highlight.id)) highlights.set(highlight.id, highlight);
  }
  if (!avatar && !posts.size && !highlights.size && !root.querySelector("header")) return { status: "pending" };
  return {
    status: "profile", username: owner, avatar, posts: [...posts.values()],
    canLoadMore: posts.size > 0 && posts.size < 160, highlights: [...highlights.values()],
  };
}

export function resolveSharedPage(
  targetUrl: string,
  allStories = false,
  more = false,
): ShareResolution & { page: string; schema: number } {
  const page = location.href;
  const currentRoute = location.pathname;
  const target = new URL(targetUrl);
  const resolved = (): ShareResolution => {
    if (loginFormVisible()) return { status: "login" };
    const registry = window.__instaRushShareRegistry?.();
    const targetHighlight = highlightIdFromPath(target.pathname);
    const currentHighlight = highlightIdFromPath(currentRoute);
    const isRedirect = !targetHighlight && /^\/(?:s|share)\//.test(target.pathname);
    const post = currentRoute.match(POST_ROUTE);
    const storyRoute = currentRoute.match(STORY_ROUTE);
    const targetStory = target.pathname.match(STORY_ROUTE);
    const targetPost = target.pathname.match(POST_ROUTE);
    if (post && (isRedirect || targetPost?.[3] === post[3])) return publication(target, post, registry);
    if (currentHighlight && (isRedirect || targetHighlight === currentHighlight)) {
      return story(target, "highlights", currentHighlight, allStories, registry);
    }
    const storyOwner = storyRoute?.[1].toLowerCase();
    if (storyOwner && storyOwner !== "highlights" &&
      (isRedirect || (!targetHighlight && targetStory?.[1].toLowerCase() === storyOwner))) {
      return story(target, storyOwner, storyRoute?.[2], allStories, registry);
    }
    const owner = pathOwner(currentRoute);
    if (owner && (isRedirect || owner === pathOwner(target.pathname))) return profile(owner, more, registry);
    return { status: "pending" };
  };
  return { ...resolved(), page, schema: 1 };
}
