import { Catalog, MessageProcessor } from "@a2ui/web_core";
import { z } from "zod";

export const ZALAVA_A2UI_PROTOCOL_VERSION = "1.0";
export const ZALAVA_A2UI_CATALOG_ID = "https://zalava.org/catalog/v1";
export const MODULE_CONFIG_COMPONENT_NAME = "ZalavaModuleConfigForm";
export const MODULE_LIST_COMPONENT_NAME = "ZalavaModuleListSurface";
export const ROLE_PERMISSIONS_COMPONENT_NAME = "ZalavaRolePermissionSurface";
export const ACCOUNTS_COMPONENT_NAME = "ZalavaAccountsSurface";
export const JOBS_COMPONENT_NAME = "ZalavaJobsSurface";
export const OPERATIONS_COMPONENT_NAME = "ZalavaOperationsSurface";
export const MODULE_DECLARATIVE_COMPONENT_NAME = "ZalavaModuleDeclarativeSurface";

export const ModuleConfigFieldSchema = z.object({
  path: z.string().min(1),
  name: z.string().optional(),
  replacementSecretName: z.string().optional(),
  label: z.string(),
  type: z.string(),
  required: z.boolean(),
  secretReference: z.boolean(),
  secretConfigured: z.boolean(),
  value: z.string(),
  description: z.string().optional(),
  sectionPath: z.string().optional(),
  sectionTitle: z.string().optional(),
  sectionDescription: z.string().optional(),
  examples: z.array(z.string()).optional(),
  exampleObservations: z.record(z.string(), z.string()).optional(),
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
  candidatePresent: z.boolean().optional(),
  discardActionId: z.string().optional(),
  discardActionToken: z.string().optional(),
  expiresAt: z.string(),
  statusMessage: z.string().optional(),
  fallbackUrl: z.string().optional(),
  fields: z.array(ModuleConfigFieldSchema),
});

export const ModuleListItemSchema = z.object({
  moduleId: z.string().min(1),
  displayName: z.string(),
  version: z.string(),
  description: z.string().optional(),
  runtimeState: z.string(),
  configurationStatus: z.string(),
  configurable: z.boolean(),
  installed: z.boolean().optional(),
  source: z.string().optional(),
  permissionCount: z.number().optional(),
  providerCount: z.number().optional(),
  lifecycleControlsEnabled: z.boolean().optional(),
  configureUrl: z.string(),
  classicUrl: z.string(),
});

export const ModuleListSurfaceSchema = z.object({
  surfaceId: z.string().min(1),
  actionId: z.string().min(1),
  actionToken: z.string().min(1),
  expiresAt: z.string(),
  lifecycleSupported: z.boolean(),
  statusMessage: z.string().optional(),
  fallbackUrl: z.string().optional(),
  modules: z.array(ModuleListItemSchema),
});

export const PermissionPersonSchema = z.object({
  id: z.string().min(1),
  name: z.string().min(1),
  role: z.string().min(1),
  enabled: z.boolean(),
});

export const PermissionToolRowSchema = z.object({
  moduleId: z.string().min(1),
  providerId: z.string().min(1),
  toolName: z.string().min(1),
  displayName: z.string().optional(),
  providerName: z.string(),
  description: z.string().optional(),
  eligible: z.boolean(),
  available: z.boolean().optional(),
  membersAllowed: z.boolean(),
  sideEffecting: z.string().optional(),
  hostAccessNote: z.string().optional(),
  accessChoice: z.string().optional(),
  accessEffective: z.string().optional(),
  accessSource: z.string().optional(),
  confirmationChoice: z.string().optional(),
  confirmationEffective: z.string().optional(),
  confirmationSource: z.string().optional(),
});

export const PermissionPageRowSchema = z.object({
  moduleId: z.string().min(1),
  pageId: z.string().min(1),
  title: z.string(),
  description: z.string().optional(),
  membersAllowed: z.boolean(),
  available: z.boolean().optional(),
  accessChoice: z.string().optional(),
  accessSource: z.string().optional(),
});

export const RolePermissionSurfaceSchema = z.object({
  surfaceId: z.string().min(1),
  moduleFilter: z.string().optional(),
  subject: z.string().optional(),
  personSelected: z.boolean().optional(),
  memberSubject: z.boolean().optional(),
  accountEnabled: z.boolean().optional(),
  people: z.array(PermissionPersonSchema).optional(),
  toolActionId: z.string().min(1),
  toolActionToken: z.string().min(1),
  confirmationActionId: z.string().optional(),
  confirmationActionToken: z.string().optional(),
  batchActionId: z.string().optional(),
  batchActionToken: z.string().optional(),
  pageActionId: z.string().min(1),
  pageActionToken: z.string().min(1),
  expiresAt: z.string(),
  statusMessage: z.string().optional(),
  fallbackUrl: z.string().optional(),
  tools: z.array(PermissionToolRowSchema),
  pages: z.array(PermissionPageRowSchema),
});

export const ModuleConfigFormApi = {
  name: MODULE_CONFIG_COMPONENT_NAME,
  schema: ModuleConfigFormSchema,
};

export const ModuleListSurfaceApi = {
  name: MODULE_LIST_COMPONENT_NAME,
  schema: ModuleListSurfaceSchema,
};

export const RolePermissionSurfaceApi = {
  name: ROLE_PERMISSIONS_COMPONENT_NAME,
  schema: RolePermissionSurfaceSchema,
};

export const AccountRowSchema = z.object({
  accountId: z.string().min(1),
  loginName: z.string().min(1),
  role: z.string().min(1),
  enabled: z.boolean(),
  passwordChangeRequired: z.boolean(),
  self: z.boolean(),
  viewPermissionsUrl: z.string().optional(),
  managePermissionsUrl: z.string().optional(),
});

export const AccountsSurfaceSchema = z.object({
  surfaceId: z.string().min(1),
  statusActionId: z.string().min(1),
  statusActionToken: z.string().min(1),
  roleActionId: z.string().min(1),
  roleActionToken: z.string().min(1),
  passwordActionId: z.string().optional(),
  passwordActionToken: z.string().optional(),
  statusMessage: z.string().optional(),
  fallbackUrl: z.string().optional(),
  accounts: z.array(AccountRowSchema),
});

export const JobRowSchema = z.object({
  taskId: z.string().min(1),
  name: z.string(),
  description: z.string().optional(),
  status: z.string(),
  createdAt: z.string(),
  detailUrl: z.string().min(1),
});

export const JobsSurfaceSchema = z.object({
  surfaceId: z.string().min(1),
  totalCount: z.number(),
  fallbackUrl: z.string().optional(),
  jobs: z.array(JobRowSchema),
});

export const OperationsProviderSchema = z.object({
  providerId: z.string().min(1),
  moduleId: z.string().min(1),
  displayName: z.string(),
  providerType: z.string(),
  toolCount: z.number(),
});

export const NativeScreenLinkSchema = z.object({
  label: z.string().min(1),
  href: z.string().min(1),
  reason: z.string(),
});

export const OperationsSurfaceSchema = z.object({
  surfaceId: z.string().min(1),
  moduleCount: z.number(),
  activeModuleCount: z.number(),
  providerCount: z.number(),
  fallbackUrl: z.string().optional(),
  providers: z.array(OperationsProviderSchema),
  nativeScreens: z.array(NativeScreenLinkSchema),
});

export const AccountsSurfaceApi = {
  name: ACCOUNTS_COMPONENT_NAME,
  schema: AccountsSurfaceSchema,
};

export const JobsSurfaceApi = {
  name: JOBS_COMPONENT_NAME,
  schema: JobsSurfaceSchema,
};

export const OperationsSurfaceApi = {
  name: OPERATIONS_COMPONENT_NAME,
  schema: OperationsSurfaceSchema,
};

export const ModuleDeclarativeItemSchema = z.object({
  id: z.string().min(1),
  title: z.string().min(1),
  subtitle: z.string().optional(),
  badge: z.string().optional(),
  actionId: z.string().optional(),
  actionLabel: z.string().optional(),
  destructive: z.boolean().optional(),
  confirmationRequired: z.boolean().optional(),
  actionValues: z.record(z.string(), z.string()).optional(),
  actionFields: z.array(z.object({
    name: z.string().min(1),
    label: z.string().min(1),
    required: z.boolean(),
  })).optional(),
});

export const ModuleDeclarativeSectionSchema = z.object({
  kind: z.string().min(1),
  heading: z.string().min(1),
  noticeText: z.string().optional(),
  items: z.array(ModuleDeclarativeItemSchema),
});

export const ModuleDeclarativeSurfaceSchema = z.object({
  surfaceId: z.string().min(1),
  moduleId: z.string().min(1),
  moduleName: z.string().optional(),
  declaredSurfaceId: z.string().min(1),
  apiVersion: z.string().min(1),
  title: z.string().min(1),
  description: z.string(),
  summary: z.string().optional(),
  statusMessage: z.string().optional(),
  actionId: z.string().min(1),
  actionToken: z.string().min(1),
  fallbackUrl: z.string().optional(),
  sections: z.array(ModuleDeclarativeSectionSchema),
});

export const ModuleDeclarativeSurfaceApi = {
  name: MODULE_DECLARATIVE_COMPONENT_NAME,
  schema: ModuleDeclarativeSurfaceSchema,
};

export const ALL_SURFACE_APIS = [
  ModuleConfigFormApi,
  ModuleListSurfaceApi,
  RolePermissionSurfaceApi,
  AccountsSurfaceApi,
  JobsSurfaceApi,
  OperationsSurfaceApi,
  ModuleDeclarativeSurfaceApi,
];

/**
 * Builds an official A2UI 1.0 MessageProcessor loaded with Zalava's strict catalog and processes
 * server-authored A2UI messages into a validated SurfaceModel.
 */
export function buildZalavaSurfaceModel(messages, componentImplementations = ALL_SURFACE_APIS) {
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
 * Extracts a trusted surface reference from server-recorded management inspection tool calls so
 * Chat can mount the matching host-owned inline surface without trusting model Markdown.
 */
export function extractTrustedSurfaceRef(tools) {
  if (!Array.isArray(tools)) return null;
  for (let i = tools.length - 1; i >= 0; i -= 1) {
    const tool = tools[i];
    if (!tool || tool.success === false) continue;
    let parsed = {};
    try {
      parsed = typeof tool.input === "string" ? JSON.parse(tool.input) : (tool.input ?? {});
    } catch {
      parsed = {};
    }
    if (tool.name === "management_modules_configuration" && typeof parsed?.moduleId === "string" && parsed.moduleId.trim()) {
      return { kind: "module-configuration", moduleId: parsed.moduleId.trim() };
    }
    if (tool.name === "management_modules_list") {
      return { kind: "module-list", moduleId: "" };
    }
    if (tool.name === "management_roles_inspect") {
      const moduleId = typeof parsed?.moduleId === "string" ? parsed.moduleId.trim() : "";
      return { kind: "role-permissions", moduleId };
    }
  }
  return null;
}

export function extractModuleConfigSurfaceId(tools) {
  const ref = extractTrustedSurfaceRef(tools);
  return ref?.kind === "module-configuration" ? ref.moduleId : null;
}
