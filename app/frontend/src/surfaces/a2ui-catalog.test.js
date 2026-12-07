import test from "node:test";
import assert from "node:assert/strict";
import {
  buildZalavaSurfaceModel,
  extractModuleConfigSurfaceId,
  extractTrustedSurfaceRef,
  MODULE_CONFIG_COMPONENT_NAME,
  MODULE_LIST_COMPONENT_NAME,
  ROLE_PERMISSIONS_COMPONENT_NAME,
  ZALAVA_A2UI_CATALOG_ID,
  ZALAVA_A2UI_PROTOCOL_VERSION,
} from "./a2ui-catalog.js";

test("buildZalavaSurfaceModel processes valid A2UI 1.0 module configuration, module list, and permission messages", () => {
  const configSurface = buildZalavaSurfaceModel([
    { version: ZALAVA_A2UI_PROTOCOL_VERSION, createSurface: { surfaceId: "s-1", catalogId: ZALAVA_A2UI_CATALOG_ID } },
    {
      version: ZALAVA_A2UI_PROTOCOL_VERSION,
      updateComponents: {
        surfaceId: "s-1",
        components: [
          {
            id: "root",
            component: MODULE_CONFIG_COMPONENT_NAME,
            moduleId: "fixture-mod",
            displayName: "Fixture Module",
            version: "1.0.0",
            configurationStatus: "ACTIVE",
            surfaceId: "s-1",
            actionId: "save_module_configuration",
            actionToken: "tok-123",
            expiresAt: "2026-12-07T14:00:00Z",
            fields: [],
          },
        ],
      },
    },
  ]);
  assert.equal(configSurface.componentsModel.get("root").properties.moduleId, "fixture-mod");

  const listSurface = buildZalavaSurfaceModel([
    { version: ZALAVA_A2UI_PROTOCOL_VERSION, createSurface: { surfaceId: "s-2", catalogId: ZALAVA_A2UI_CATALOG_ID } },
    {
      version: ZALAVA_A2UI_PROTOCOL_VERSION,
      updateComponents: {
        surfaceId: "s-2",
        components: [
          {
            id: "root",
            component: MODULE_LIST_COMPONENT_NAME,
            surfaceId: "s-2",
            actionId: "module_lifecycle",
            actionToken: "tok-list",
            expiresAt: "2026-12-07T14:00:00Z",
            lifecycleSupported: true,
            modules: [
              {
                moduleId: "demo",
                displayName: "Demo",
                version: "1.0.0",
                runtimeState: "ACTIVE",
                configurationStatus: "ACTIVE",
                configurable: true,
                configureUrl: "/modules/demo/configure-surface",
                classicUrl: "/modules/demo",
              },
            ],
          },
        ],
      },
    },
  ]);
  assert.equal(listSurface.componentsModel.get("root").properties.modules.length, 1);

  const permSurface = buildZalavaSurfaceModel([
    { version: ZALAVA_A2UI_PROTOCOL_VERSION, createSurface: { surfaceId: "s-3", catalogId: ZALAVA_A2UI_CATALOG_ID } },
    {
      version: ZALAVA_A2UI_PROTOCOL_VERSION,
      updateComponents: {
        surfaceId: "s-3",
        components: [
          {
            id: "root",
            component: ROLE_PERMISSIONS_COMPONENT_NAME,
            surfaceId: "s-3",
            toolActionId: "update_tool_access",
            toolActionToken: "tok-tool",
            pageActionId: "update_page_access",
            pageActionToken: "tok-page",
            expiresAt: "2026-12-07T14:00:00Z",
            tools: [],
            pages: [],
          },
        ],
      },
    },
  ]);
  assert.equal(permSurface.componentsModel.get("root").properties.toolActionId, "update_tool_access");
});

test("buildZalavaSurfaceModel rejects forged protocol versions and unknown catalogs", () => {
  assert.throws(() =>
    buildZalavaSurfaceModel([
      { version: "0.8", createSurface: { surfaceId: "s-bad", catalogId: ZALAVA_A2UI_CATALOG_ID } },
    ]),
  );
  assert.throws(() =>
    buildZalavaSurfaceModel([
      { version: "1.0", createSurface: { surfaceId: "s-bad", catalogId: "https://evil.invalid/catalog" } },
    ]),
  );
});

test("extractTrustedSurfaceRef maps succeeded management tools to trusted surface kinds", () => {
  assert.deepEqual(
    extractTrustedSurfaceRef([{ name: "management_modules_list", success: true, input: "{}" }]),
    { kind: "module-list", moduleId: "" },
  );
  assert.deepEqual(
    extractTrustedSurfaceRef([{ name: "management_roles_inspect", success: true, input: '{"moduleId":"demo"}' }]),
    { kind: "role-permissions", moduleId: "demo" },
  );
  assert.equal(
    extractModuleConfigSurfaceId([
      { name: "management_modules_configuration", success: true, input: '{"moduleId":"demo-mod"}' },
    ]),
    "demo-mod",
  );
  assert.equal(
    extractTrustedSurfaceRef([{ name: "management_modules_list", success: false, input: "{}" }]),
    null,
  );
});
