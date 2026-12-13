const STORY_VIEWER = /^\/stories\/(?!highlights(?:\/|$))[A-Za-z0-9_.]{1,30}(?:\/\d+)?\/?$/;
const HIGHLIGHT_ROUTE = /^\/stories\/highlights\/(\d{1,30})\/?$/;
const SHORT_STORY = /^\/s\/([A-Za-z0-9_-]{1,54}(?:=|%3[dD]){0,2})\/?$/;

export function highlightIdFromPath(path: string): string | undefined {
  const direct = HIGHLIGHT_ROUTE.exec(path)?.[1];
  if (direct) return direct;
  const token = SHORT_STORY.exec(path)?.[1];
  if (!token) return undefined;
  try {
    const decoded = atob(token.replace(/%3d/gi, "=").replace(/-/g, "+").replace(/_/g, "/"));
    return /^highlight:(\d{1,30})$/.exec(decoded)?.[1];
  } catch {
    return undefined;
  }
}

export function isStoryViewerPath(path: string): boolean {
  return STORY_VIEWER.test(path) || highlightIdFromPath(path) !== undefined;
}
