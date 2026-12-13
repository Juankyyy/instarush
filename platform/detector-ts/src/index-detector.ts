import { detectVisible, type DetectPayload } from "./detector.ts";
import { postDetectResult } from "./bridge.ts";
import { resolveSharedPage } from "./quick-share.ts";

declare global {
  interface Window {
    __instaRushDetect?: (requestId: string, includeDiagnostics?: boolean) => DetectPayload | undefined;
    __instaRushResolveShare?: typeof resolveSharedPage;
  }
}

/**
 * Punto de entrada llamado por Kotlin vía evaluateJavascript.
 * Con bridge (WebMessageListener) publica el resultado y devuelve undefined;
 * sin bridge devuelve el payload como valor para el fallback.
 */
window.__instaRushDetect = (requestId: string, includeDiagnostics = false): DetectPayload | undefined => {
  const payload = detectVisible(includeDiagnostics === true);
  if (postDetectResult(requestId, payload)) return undefined;
  return payload;
};
if (window.__instaRushQuickShareEnabled === true) window.__instaRushResolveShare = resolveSharedPage;
