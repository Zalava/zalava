import test from "node:test";
import assert from "node:assert/strict";
import {
  buildZalavaSurfaceModel,
  extractModuleConfigSurfaceId,
  MODULE_CONFIG_COMPONENT_NAME,
  ZALAVA_A2UI_CATALOG_ID,
  ZALAVA_A2UI_PROTOCOL_VERSION,
} from "./a2ui-catalog.js";

test("buildZalavaSurfaceModel processes valid A2UI 1.0 module configuration messages", () => {
  const surface = buildZalavaSurfaceModel([
    {
      version: ZALAVA_A2UI_PROTOCOL_VERSION,
      createSurface: { surfaceId: "s-1", catalogId: ZALAVA_A2UI_CATALOG_ID },
    },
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
            statusMessage: "",
            fallbackUrl: "/modules/fixture-mod",
            fields: [
              {
                path: "endpoint",
                label: "Endpoint",
                type: "string",
                required: true,
                secretReference: false,
                secretConfigured: false,
                value: "https://example.invalid",
                description: "Target URL",
              },
            ],
          },
        ],
      },
    },
  ]);
  const root = surface.componentsModel.get("root");
  assert.equal(root.properties.moduleId, "fixture-mod");
  assert.equal(root.properties.fields.length, 1);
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

test("extractModuleConfigSurfaceId extracts moduleId only from succeeded management_modules_configuration tools", () => {
  assert.equal(
    extractModuleConfigSurfaceId([
      { name: "management_modules_configuration", success: true, input: '{"moduleId":"demo-mod"}' },
    ]),
    "demo-mod",
  );
  assert.equal(
    extractModuleConfigSurfaceId([
      { name: "management_modules_configuration", success: false, input: '{"moduleId":"demo-mod"}' },
    ]),
    null,
  );
  assert.equal(extractModuleConfigSurfaceId([{ name: "other_tool", success: true, input: '{"moduleId":"x"}' }]), null);
});
