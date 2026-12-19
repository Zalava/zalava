package org.zalava.assistant.voice.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class SpokenReplyFormatterTest {

  @Test
  void preservesNaturalSpanishResponseAndCleanPunctuation() {
    String reply = "He encendido la luz del salón y la temperatura es de 21,5 grados.";
    assertThat(SpokenReplyFormatter.format(reply, 600)).isEqualTo(reply);
  }

  @Test
  void stripsMarkdownTablesCodeBlocksRawJsonAndEntityIdsWhileKeepingSpokenSummary() {
    String reply =
        """
        ### Estado del salón

        He encendido la **lámpara principal** (`light.living_room_lamp`) y el televisor (media_player.salon_tv).
        La consulta [ver detalles](https://example.local/runs/123) completó con éxito.

        | Dispositivo | Estado | Identificador |
        | --- | --- | --- |
        | Lámpara | Encendida | light.living_room_lamp |
        | Televisor | Encendido | media_player.salon_tv |

        ```json
        {"entity_id": "light.living_room_lamp", "state": "on"}
        ```
        {"runId": "550e8400-e29b-41d4-a716-446655440000"}
        """;

    String spoken = SpokenReplyFormatter.format(reply, 600);

    assertThat(spoken)
        .contains("Estado del salón")
        .contains("He encendido la lámpara principal y el televisor.")
        .contains("La consulta ver detalles completó con éxito.")
        .doesNotContain("light.living_room_lamp")
        .doesNotContain("media_player.salon_tv")
        .doesNotContain("550e8400-e29b-41d4-a716-446655440000")
        .doesNotContain("```")
        .doesNotContain("| Dispositivo")
        .doesNotContain("\"entity_id\"")
        .doesNotContain("https://")
        .doesNotContain("**")
        .doesNotContain("()")
        .doesNotContain("[]");
  }

  @Test
  void returnsSpanishFallbackWhenReplyContainsOnlyCodeOrJson() {
    String reply =
        """
        ```json
        {"status": "ok", "id": "sensor.temp_1"}
        ```
        """;

    assertThat(SpokenReplyFormatter.format(reply, 600))
        .isEqualTo("See the response details on the screen.");
    assertThat(
            SpokenReplyFormatter.format(reply, VoiceChannelSettings.DEFAULT_MAX_SPOKEN_CHARS, "es"))
        .isEqualTo("Consulta los detalles de la respuesta en pantalla.");
    assertThat(SpokenReplyFormatter.format(reply, 320, "es-ES"))
        .isEqualTo("Consulta los detalles de la respuesta en pantalla.");
    assertThat(VoiceChannelSettings.DEFAULT_MAX_SPOKEN_CHARS).isEqualTo(320);
    assertThat(SpokenReplyFormatter.format("   ", 600)).isEmpty();
  }

  @Test
  void truncatesAtSentenceOrWordBoundaryWithinMaxChars() {
    String reply =
        "La primera frase confirma que la luz está encendida. La segunda frase añade mucha información adicional que supera claramente el límite configurado para hablar.";

    String formatted = SpokenReplyFormatter.format(reply, 70);

    assertThat(formatted.length()).isLessThanOrEqualTo(70);
    assertThat(formatted).isEqualTo("La primera frase confirma que la luz está encendida.");
  }

  @Test
  void rejectsTooSmallMaxChars() {
    assertThatIllegalArgumentException().isThrownBy(() -> SpokenReplyFormatter.format("Hola", 10));
  }
}
