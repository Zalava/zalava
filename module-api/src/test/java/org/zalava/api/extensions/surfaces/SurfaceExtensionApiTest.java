package org.zalava.api.extensions.surfaces;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.zalava.api.InvocationContext;

class SurfaceExtensionApiTest {

  @Test
  void descriptorSnapshotAndActionContractsValidateInputs() {
    SurfaceActionField field = new SurfaceActionField("item", "Item name", "text", true);
    SurfaceActionDescriptor toggle =
        new SurfaceActionDescriptor("toggle-item", "Toggle", false, false, List.of(field));
    SurfaceDescriptor descriptor =
        new SurfaceDescriptor(
            "demo-surface",
            SurfaceApiVersion.V1,
            "Demo surface",
            "Deterministic module surface",
            SurfaceAccessPolicy.ADMIN_ONLY,
            List.of(toggle));

    assertEquals("1.0", SurfaceApiVersion.V1.wireValue());
    assertEquals("item-list", SurfaceSectionKind.ITEM_LIST.wireValue());
    assertTrue(descriptor.hasAction("toggle-item"));
    assertFalse(descriptor.hasAction("unknown"));
    assertFalse(descriptor.hasAction(" "));

    SurfaceSnapshot snapshot =
        SurfaceSnapshot.builder(descriptor)
            .summary("1 item")
            .statusMessage("Ready")
            .addSection(
                SurfaceSection.keyValue(
                    "Metadata", List.of(SurfaceItem.keyValue("k1", "Owner", "Module"))))
            .addSection(
                SurfaceSection.itemList(
                    "Items",
                    List.of(
                        SurfaceItem.actionable(
                            "i1",
                            "Milk",
                            "2L",
                            "Open",
                            "toggle-item",
                            "Done",
                            Map.of("itemId", "i1")))))
            .addSection(SurfaceSection.notice("Note", "No arbitrary HTML"))
            .build();

    assertEquals(3, snapshot.sections().size());
    assertEquals("Ready", snapshot.statusMessage());

    SurfaceActionResult accepted = SurfaceActionResult.accepted("Saved", snapshot);
    assertEquals(SurfaceActionResult.Status.ACCEPTED, accepted.status());
    SurfaceActionResult failed =
        SurfaceActionResult.validationFailed("Invalid", Map.of("item", "Required"));
    assertEquals(SurfaceActionResult.Status.VALIDATION_FAILED, failed.status());
    SurfaceActionResult rejected = SurfaceActionResult.rejected("Denied");
    assertEquals(SurfaceActionResult.Status.REJECTED, rejected.status());

    // Undeclared actionId on item is rejected
    assertThrows(
        IllegalArgumentException.class,
        () ->
            SurfaceSnapshot.builder(descriptor)
                .addSection(
                    SurfaceSection.itemList(
                        "Bad",
                        List.of(
                            SurfaceItem.actionable(
                                "i2", "Bad", "", "", "undeclared-action", "Go", Map.of()))))
                .build());

    // Invalid IDs and missing accepted snapshot are rejected
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new SurfaceDescriptor(
                "INVALID ID",
                SurfaceApiVersion.V1,
                "T",
                "D",
                SurfaceAccessPolicy.ADMIN_ONLY,
                List.of()));
    assertThrows(
        IllegalArgumentException.class,
        () -> new SurfaceActionDescriptor("BAD ID", "Go", false, false));
    assertThrows(
        IllegalArgumentException.class,
        () -> new SurfaceActionResult(SurfaceActionResult.Status.ACCEPTED, "ok", Map.of(), null));

    // Default handleAction rejects on read-only surface
    ZalavaSurfaceExtension readOnly =
        new ZalavaSurfaceExtension() {
          @Override
          public SurfaceDescriptor descriptor() {
            return descriptor;
          }

          @Override
          public SurfaceSnapshot render(InvocationContext context) {
            return snapshot;
          }
        };
    SurfaceActionResult defaultOutcome =
        readOnly.handleAction(
            new SurfaceActionRequest(
                "demo-surface",
                "toggle-item",
                Map.of(),
                new InvocationContext("a", false, Map.of())));
    assertEquals(SurfaceActionResult.Status.REJECTED, defaultOutcome.status());
  }
}
