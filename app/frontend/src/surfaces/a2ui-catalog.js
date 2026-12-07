import { Catalog, MessageProcessor } from "@a2ui/web_core";
import { z } from "zod";

export const ZALAVA_A2UI_PROTOCOL_VERSION = "1.0";
export const ZALAVA_A2UI_CATALOG_ID = "https://zalava.org/catalog/v1";
export const MODULE_CONFIG_COMPONENT_NAME = "ZalavaModuleConfigForm";

export const ModuleConfigFieldSchema = z.object({
  path: z.string().min(1),
  label: z.string(),
  type: z.string(),
  required: z.boolean(),
  secretReference: z.boolean(),
  secretConfigured: z.boolean(),
  value: z.string(),
  description: z.string().optional(),
  error: z.string().optional(),
});

export const ModuleConfigFormSchema = z.object({
  moduleId: z.string().min(1),
  displayName: z.string(),
  version: z.string(),
  configurationStatus: z.string(),
  surfaceId: z.string().min(1),
  actionId: z.string().min(1),
  actionToken: z.string().min(1),
  expiresAt: z.string(),
  statusMessage: z.string().optional(),
  fallbackUrl: z.string().optional(),
  fields: z.array(ModuleConfigFieldSchema),
});

export const ModuleConfigFormApi = {
  name: MODULE_CONFIG_COMPONENT_NAME,
  schema: ModuleConfigFormSchema,
};

/**
 * Builds an official A2UI 1.0 MessageProcessor loaded with Zalava's strict catalog and processes
 * server-authored A2UI messages into a validated SurfaceModel.
 */
export function buildZalavaSurfaceModel(messages, componentImplementations = [ModuleConfigFormApi]) {
  const catalog = new Catalog(ZALAVA_A2UI_CATALOG_ID, ZALAVA_A2UI_PROTOCOL_VERSION, componentImplementations, []);
  const processor = new MessageProcessor([catalog]);
  processor.processMessages(messages);
  const createOp = messages.find((msg) => msg && typeof msg === "object" && msg.createSurface);
  const surfaceId = createOp?.createSurface?.surfaceId;
  if (!surfaceId) {
    throw new Error("Missing createSurface message");
  }
  const surface = processor.model.getSurface(surfaceId);
  if (!surface) {
    throw new Error(`Surface ${surfaceId} could not be created`);
  }
  return surface;
}

/**
 * Extracts a moduleId from a server-recorded management_modules_configuration tool call so Chat can
 * mount the trusted host-owned inline surface without trusting model Markdown.
 */
export function extractModuleConfigSurfaceId(tools) {
  if (!Array.isArray(tools)) return null;
  for (let i = tools.length - 1; i >= 0; i -= 1) {
    const tool = tools[i];
    if (!tool || tool.success === false) continue;
    if (tool.name !== "management_modules_configuration") continue;
    try {
      const parsed = typeof tool.input === "string" ? JSON.parse(tool.input) : tool.input;
      if (parsed && typeof parsed.moduleId === "string" && parsed.moduleId.trim()) {
        return parsed.moduleId.trim();
      }
    } catch {
      // Ignore malformed preview
    }
  }
  return null;
}
