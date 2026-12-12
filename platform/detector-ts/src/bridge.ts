/**
 * Contrato JS/Kotlin del detector: mensajes con versión de esquema,
 * requestId, página y tipo. Kotlin valida origen, marco principal,
 * requestId en vuelo y página esperada antes de aceptar el payload.
 * Si el bridge no existe (WebView antigua), el detector devuelve el payload
 * como valor de evaluateJavascript con la misma validación en Kotlin.
 */

export const BRIDGE_NAME = "__instaRushBridge";
export const SCHEMA_VERSION = 1;

interface Bridge {
  postMessage?: (message: string) => void;
}

export function postDetectResult(requestId: string, payload: unknown): boolean {
  const bridge = (window as unknown as Record<string, unknown>)[BRIDGE_NAME] as Bridge | undefined;
  if (!bridge || typeof bridge.postMessage !== "function") return false;
  bridge.postMessage(
    JSON.stringify({
      schema: SCHEMA_VERSION,
      requestId,
      page: location.href,
      type: "detect-result",
      payload,
    }),
  );
  return true;
}
