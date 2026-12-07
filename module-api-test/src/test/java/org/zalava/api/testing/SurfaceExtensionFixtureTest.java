package org.zalava.api.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.zalava.api.InvocationContext;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ZalavaModule;
import org.zalava.api.extensions.surfaces.SurfaceAccessPolicy;
import org.zalava.api.extensions.surfaces.SurfaceActionDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceActionRequest;
import org.zalava.api.extensions.surfaces.SurfaceActionResult;
import org.zalava.api.extensions.surfaces.SurfaceApiVersion;
import org.zalava.api.extensions.surfaces.SurfaceDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceItem;
import org.zalava.api.extensions.surfaces.SurfaceSection;
import org.zalava.api.extensions.surfaces.SurfaceSnapshot;
import org.zalava.api.extensions.surfaces.ZalavaSurfaceExtension;

class SurfaceExtensionFixtureTest {

  @Test
  void exercisesDeclarativeSurfaceRenderingAndActions() {
    SurfaceDescriptor descriptor =
        new SurfaceDescriptor(
            "checklist",
            SurfaceApiVersion.V1,
            "Checklist",
            "Sample module checklist",
            SurfaceAccessPolicy.AUTHENTICATED_ACTOR,
            List.of(new SurfaceActionDescriptor("complete", "Complete", false, false)));
    ZalavaSurfaceExtension extension =
        new ZalavaSurfaceExtension() {
          @Override
          public SurfaceDescriptor descriptor() {
            return descriptor;
          }

          @Override
          public SurfaceSnapshot render(InvocationContext context) {
            return SurfaceSnapshot.builder(descriptor)
                .summary("1 open item")
                .addSection(
                    SurfaceSection.itemList(
                        "Tasks",
                        List.of(
                            SurfaceItem.actionable(
                                "t1", "Verify API", "", "Open", "complete", "Done", Map.of()))))
                .build();
          }

          @Override
          public SurfaceActionResult handleAction(SurfaceActionRequest request) {
            return SurfaceActionResult.accepted(
                "Completed",
                SurfaceSnapshot.builder(descriptor)
                    .summary("0 open items")
                    .statusMessage("Completed")
                    .build());
          }
        };

    ZalavaModule module =
        new ZalavaModule() {
          @Override
          public ModuleDescriptor descriptor() {
            return new ModuleDescriptor("demo-mod", "1.0.0", "Demo", "Fixture module");
          }

          @Override
          public List<ProviderFactory> providerFactories() {
            return List.of();
          }

          @Override
          public List<ZalavaSurfaceExtension> surfaceExtensions() {
            return List.of(extension);
          }
        };

    try (ModuleContractKit kit = ModuleContractKit.of(module)) {
      SurfaceExtensionFixture fixture = kit.surfaces();
      assertEquals(1, fixture.descriptors().size());
      InvocationContext ctx = new InvocationContext("actor-1", true, Map.of());
      SurfaceSnapshot snapshot = fixture.render("checklist", ctx);
      assertEquals("1 open item", snapshot.summary());
      SurfaceActionResult result = fixture.invokeAction("checklist", "complete", Map.of(), ctx);
      assertEquals(SurfaceActionResult.Status.ACCEPTED, result.status());
      assertThrows(
          IllegalArgumentException.class,
          () -> fixture.invokeAction("checklist", "undeclared", Map.of(), ctx));
      assertThrows(IllegalArgumentException.class, () -> fixture.render("missing", ctx));
    } catch (Exception ex) {
      throw new RuntimeException(ex);
    }
  }
}
