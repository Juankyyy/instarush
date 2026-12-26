import { mediaDimensions, mediaId, progressiveUrl, type MediaDimensions, type StorySource } from "./shared.ts";

type Json = Record<string, unknown>;

export interface ShareAsset extends Partial<MediaDimensions> {
  id: string;
  kind: "image" | "video";
  url?: string;
  previewUrl?: string;
  audioUrl?: string;
}

interface MediaRecord extends ShareAsset {
  owner?: string;
}

export interface SharePost {
  url: string;
  previewUrl?: string;
  carousel: boolean;
  video: boolean;
}

export interface ShareHighlight {
  id: string;
  title?: string;
  previewUrl?: string;
}

interface Publication {
  ids: string[];
  carousel: boolean;
}

const USER = /^[A-Za-z0-9_.]{1,30}$/;
export const POST_ROUTE = /^\/(?:([A-Za-z0-9_.]{1,30})\/)?(p|reels?|tv)\/([A-Za-z0-9_-]{1,64})\/?$/;
export const STORY_ROUTE = /^\/stories\/([A-Za-z0-9_.]{1,30})(?:\/(\d{1,30}))?\/?$/;
export const MAX_PROFILE_HIGHLIGHTS = 160;
const CODE = /^[A-Za-z0-9_-]{1,64}$/;

function object(value: unknown): Json | undefined {
  return value && typeof value === "object" && !Array.isArray(value) ? value as Json : undefined;
}

function list(value: unknown): unknown[] {
  return Array.isArray(value) ? value : [];
}

function username(value: unknown): string | undefined {
  return typeof value === "string" && USER.test(value) ? value.toLowerCase() : undefined;
}

function idOf(item: Json): string | null {
  return mediaId(item.pk) ?? mediaId(item.id) ?? mediaId(item.media_id);
}

function highlightSummary(item: Json, inTray = false): ShareHighlight | undefined {
  const namedId = [item.id, item.pk].map(value =>
    typeof value === "string" ? /^highlight:(\d{1,30})$/.exec(value)?.[1] : undefined,
  ).find(Boolean);
  const id = namedId ?? (inTray || item.__typename === "GraphHighlightReel" ? idOf(item) : null);
  if (!id) return undefined;
  const title = typeof item.title === "string" ? item.title.trim().slice(0, 120) : undefined;
  const cover = object(item.cover_media);
  const previewUrl = progressiveUrl(object(cover?.cropped_image_version)?.url) ??
    progressiveUrl(object(item.cover_media_cropped_thumbnail)?.url) ??
    progressiveUrl(cover?.thumbnail_src) ?? (cover && imageVersions(cover).preview);
  return { id, title, previewUrl };
}

function highlightOwner(item: Json): string | undefined {
  return username(object(item.owner)?.username) ?? username(object(item.user)?.username);
}

function imageVersions(item: Json): { full?: string; preview?: string; dimensions?: MediaDimensions } {
  const variants = [...list(object(item.image_versions2)?.candidates).slice(0, 16),
    ...list(item.display_resources).slice(0, 16)]
    .flatMap(value => {
      const variant = object(value);
      const url = progressiveUrl(variant?.url ?? variant?.src);
      const width = variant?.width ?? variant?.config_width;
      const height = variant?.height ?? variant?.config_height;
      return url ? [{ url, width: Number(width) || 0, dimensions: mediaDimensions(width, height) }] : [];
    })
    .sort((a, b) => b.width - a.width);
  return {
    full: variants[0]?.url ?? progressiveUrl(item.display_url ?? item.display_src) ?? undefined,
    dimensions: variants[0]?.dimensions ??
      (!variants.length ? mediaDimensions(object(item.dimensions)?.width, object(item.dimensions)?.height) : undefined),
    preview: progressiveUrl(item.thumbnail_src) ??
      variants.find(value => value.width > 0 && value.width <= 640)?.url ?? variants[0]?.url,
  };
}

function keepBounded<K, V>(map: Map<K, V>, key: K, value: V, limit: number): void {
  map.delete(key);
  map.set(key, value);
  if (map.size > limit) {
    const oldest = map.keys().next();
    if (!oldest.done) map.delete(oldest.value);
  }
}

export class ShareMetadata {
  private readonly media = new Map<string, MediaRecord | null>();
  private readonly posts = new Map<string, Publication | null>();
  private readonly profiles = new Map<string, { avatar?: ShareAsset; posts: Map<string, SharePost> }>();
  private readonly highlights = new Map<string, Map<string, ShareHighlight>>();

  constructor(private readonly videoSource: (id: string) => StorySource | null) {}

  observe(item: Json): void {
    const id = idOf(item);
    const rawCode = item.shortcode ?? item.code;
    const code = typeof rawCode === "string" && CODE.test(rawCode) &&
      (item.shortcode == null || item.code == null || item.shortcode === item.code) ? rawCode : undefined;
    const children = Array.isArray(item.carousel_media) ? item.carousel_media :
      list(object(item.edge_sidecar_to_children)?.edges).map(edge => object(edge)?.node);
    const carousel = children.length > 0 || String(item.media_type) === "8" || item.__typename === "GraphSidecar";
    if (id && carousel && code) {
      const ids = children.slice(0, 21).map(child => {
        const node = object(child);
        return node ? idOf(node) : null;
      });
      if (ids.length >= 2 && ids.length <= 20 && ids.every((value): value is string => !!value && value !== id) &&
        new Set(ids).size === ids.length) {
        this.rememberPost(code, { ids, carousel: true });
      } else if (!this.posts.has(code)) {
        // A response can identify a carousel before sending its children.
        this.rememberPost(code, { ids: [], carousel: true });
      }
    } else if (id) {
      const video = item.is_video === true || String(item.media_type) === "2" || item.__typename === "GraphVideo" ||
        Array.isArray(item.video_versions) || typeof item.video_url === "string" ||
        typeof item.video_dash_manifest === "string" || typeof item.dash_manifest === "string" ||
        typeof object(item.dash_info)?.video_dash_manifest === "string";
      const images = imageVersions(item);
      if (video || images.full || String(item.media_type) === "1" || item.__typename === "GraphImage") {
        const previous = this.media.get(id);
        const owner = username(object(item.user)?.username ?? object(item.owner)?.username);
        const conflict = previous === null || (previous?.owner && owner && previous.owner !== owner);
        const kind = video || previous?.kind === "video" ? "video" : "image";
        const dimensions = kind === "image" ? images.dimensions ??
          ((!images.full || images.full === previous?.url) ? previous : undefined) : undefined;
        const record: MediaRecord = {
          id, kind, owner: owner ?? previous?.owner,
          url: kind === "image" ? images.full ?? previous?.url : undefined,
          previewUrl: images.preview ?? images.full ?? previous?.previewUrl,
          ...mediaDimensions(dimensions?.width, dimensions?.height),
        };
        keepBounded(this.media, id, conflict ? null : record, 360);
        if (code) this.rememberPost(code, { ids: [id], carousel: false });
      }
    }
    const name = username(item.username);
    if (name) this.observeProfile(name, item);
    const owner = highlightOwner(item);
    const highlight = owner && highlightSummary(item);
    if (owner && highlight) this.rememberHighlight(owner, highlight);
  }

  private rememberPost(code: string, next: Publication): void {
    const previous = this.posts.get(code);
    const conflict = previous === null ||
      (previous && (previous.carousel !== next.carousel || (previous.ids.length > 0 && next.ids.length > 0 &&
        (previous.ids.length !== next.ids.length || previous.ids.some((id, index) => id !== next.ids[index])))));
    keepBounded(this.posts, code, conflict ? null : next.ids.length ? next : previous ?? next, 160);
  }

  private observeProfile(name: string, item: Json): void {
    const highlights = [
      ...list(item.highlight_reels).slice(0, MAX_PROFILE_HIGHLIGHTS),
      ...list(object(item.edge_highlight_reels)?.edges).slice(0, MAX_PROFILE_HIGHLIGHTS)
        .map(edge => object(edge)?.node),
    ];
    for (const value of highlights) {
      const node = object(value);
      if (!node) continue;
      const owner = highlightOwner(node);
      const highlight = highlightSummary(node, true);
      if (highlight && (!owner || owner === name)) this.rememberHighlight(name, highlight);
    }
    const avatarInfo = object(item.hd_profile_pic_url_info);
    const exactAvatar = progressiveUrl(avatarInfo?.url);
    const avatarUrl = exactAvatar ?? progressiveUrl(item.profile_pic_url_hd);
    const thumbnail = progressiveUrl(item.profile_pic_url);
    const edges = list(object(item.edge_owner_to_timeline_media)?.edges);
    const tiles = [...edges.slice(0, 120).map(edge => object(edge)?.node), ...list(item.timeline_media).slice(0, 120)];
    if (!avatarUrl && !thumbnail && !tiles.length) return;
    const profile = this.profiles.get(name) ?? { posts: new Map<string, SharePost>() };
    if (avatarUrl || (!profile.avatar && thumbnail)) {
      const url = avatarUrl ?? thumbnail!;
      const previous = profile.avatar;
      profile.avatar = {
        id: name, kind: "image", url, previewUrl: thumbnail ?? url,
        ...((exactAvatar ? mediaDimensions(avatarInfo?.width, avatarInfo?.height) : undefined) ??
          (previous?.url === url ? mediaDimensions(previous?.width, previous?.height) : undefined)),
      };
    }
    for (const tile of tiles) {
      const node = object(tile);
      const code = node?.shortcode ?? node?.code;
      if (!node || typeof code !== "string" || !CODE.test(code)) continue;
      const owner = username(object(node.owner)?.username ?? object(node.user)?.username);
      if (owner && owner !== name) continue;
      const carousel = !!node.edge_sidecar_to_children || node.__typename === "GraphSidecar" ||
        String(node.media_type) === "8" || Array.isArray(node.carousel_media);
      const video = node.is_video === true || node.__typename === "GraphVideo" || String(node.media_type) === "2";
      const isReel = node.product_type === "clips" && !carousel;
      const images = imageVersions(node);
      if (profile.posts.has(code) || profile.posts.size < 160) {
        profile.posts.set(code, {
          url: `/${isReel ? "reel" : "p"}/${code}/`, previewUrl: images.preview ?? images.full, carousel, video,
        });
      }
    }
    keepBounded(this.profiles, name, profile, 16);
  }

  private rememberHighlight(owner: string, highlight: ShareHighlight): void {
    const collections = this.highlights.get(owner) ?? new Map<string, ShareHighlight>();
    const previous = collections.get(highlight.id);
    if (previous || collections.size < MAX_PROFILE_HIGHLIGHTS) {
      collections.set(highlight.id, {
        id: highlight.id,
        title: highlight.title || previous?.title,
        previewUrl: highlight.previewUrl ?? previous?.previewUrl,
      });
    }
    keepBounded(this.highlights, owner, collections, 16);
  }

  profileHighlights(name: string): Iterable<ShareHighlight> {
    return this.highlights.get(name)?.values() ?? [];
  }

  asset(id: string): ShareAsset | undefined {
    const record = this.media.get(id);
    if (record === null) return undefined;
    const source = this.videoSource(id);
    if (source || record?.kind === "video") {
      return {
        id, kind: "video", previewUrl: record?.previewUrl, url: source?.url, audioUrl: source?.audioUrl,
        ...mediaDimensions(source?.width, source?.height),
      };
    }
    if (record) return {
      id, kind: record.kind, url: record.url, previewUrl: record.previewUrl,
      ...mediaDimensions(record.width, record.height),
    };
    return undefined;
  }

  owner(id: string): string | undefined {
    return this.media.get(id)?.owner;
  }

  publication(code: string): Publication | null | undefined {
    return this.posts.get(code);
  }

  profile(name: string) {
    return this.profiles.get(name);
  }
}

export function sharedSlideIndex(search: string): number | undefined {
  const values = new URLSearchParams(search).getAll("img_index");
  return values.length === 1 && /^[1-9]\d?$/.test(values[0]) ? Number(values[0]) - 1 : undefined;
}
