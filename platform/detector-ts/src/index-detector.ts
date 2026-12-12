import { detectVisible, type DetectPayload } from "./detector.ts";
import { postDetectResult } from "./bridge.ts";

declare global {
  interface Window {
    __instaRushDetect?: (requestId: string) => DetectPayload | undefined;
  }
}

/**
 * Punto de entrada llamado por Kotlin vía evaluateJavascript.
 * Con bridge (WebMessageListener) publica el resultado y devuelve undefined;
 * sin bridge devuelve el payload como valor para el fallback.
 */
window.__instaRushDetect = (requestId: string): DetectPayload | undefined => {
  const payload = detectVisible();
  if (postDetectResult(requestId, payload)) return undefined;
  return payload;
};
