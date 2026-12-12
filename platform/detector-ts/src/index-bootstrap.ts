import { installStoryRegistry } from "./story-registry.ts";

/**
 * Bootstrap mínimo de document-start: solo instala el registro pasivo de
 * stories. No recorre el DOM ni bloquea la carga; el escaneo DOM completo
 * ocurre bajo demanda con el script del detector.
 */
installStoryRegistry();
