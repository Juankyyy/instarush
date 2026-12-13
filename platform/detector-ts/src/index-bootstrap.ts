import { installStoryRegistry } from "./story-registry.ts";
import { installStoryViewportFix } from "./story-viewport.ts";

// Full media detection still runs only on demand.
installStoryRegistry();
installStoryViewportFix();
