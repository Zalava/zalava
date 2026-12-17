package org.zalava.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.UrlResource;

class WorkspaceLanguageSettingsTest {
  @TempDir Path workspace;

  @Test
  void defaultsToEnglishAndPersistsNormalizedLanguageOverrides() throws Exception {
    WorkspaceLanguageSettings settings =
        new WorkspaceLanguageSettings(new UrlResource(workspace.toUri() + "/"));
    assertThat(settings.current()).isEqualTo("en");
    assertThat(settings.customized()).isFalse();
    assertThat(settings.choices())
        .extracting(WorkspaceLanguageSettings.LanguageChoice::code)
        .contains("en", "es");

    settings.save("es");
    assertThat(settings.current()).isEqualTo("es");
    assertThat(settings.customized()).isTrue();

    WorkspaceLanguageSettings reloaded =
        new WorkspaceLanguageSettings(new UrlResource(workspace.toUri() + "/"));
    assertThat(reloaded.current()).isEqualTo("es");

    reloaded.save(" es_es ");
    assertThat(reloaded.current()).isEqualTo("es-ES");

    reloaded.reset();
    assertThat(reloaded.current()).isEqualTo("en");
    assertThat(reloaded.customized()).isFalse();
    assertThat(workspace.resolve("workspace-language.txt")).doesNotExist();
  }

  @Test
  void rejectsInvalidLanguageTagsWithoutOverwritingExistingChoice() throws Exception {
    WorkspaceLanguageSettings settings =
        new WorkspaceLanguageSettings(new UrlResource(workspace.toUri() + "/"));
    settings.save("es");
    for (String invalid : new String[] {null, "", "   ", "english", "12", "es-123"}) {
      assertThatThrownBy(() -> settings.save(invalid))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("valid language code");
    }
    assertThat(settings.current()).isEqualTo("es");
  }

  @Test
  void fallsBackToEnglishWhenPersistedFileIsCorrupt() throws Exception {
    Files.writeString(workspace.resolve("workspace-language.txt"), "invalid-tag");
    WorkspaceLanguageSettings settings =
        new WorkspaceLanguageSettings(new UrlResource(workspace.toUri() + "/"));
    assertThat(settings.current()).isEqualTo("en");
  }
}
