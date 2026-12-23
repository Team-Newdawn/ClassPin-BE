package com.ohpin;

import static org.assertj.core.api.Assertions.*;

import com.ohpin.folder.dto.CreateFolderRequest;
import com.ohpin.folder.dto.UpdateFolderRequest;
import com.ohpin.folder.entity.Folder;
import com.ohpin.material.dto.CreateMaterialRequest;
import com.ohpin.material.entity.Material;
import com.ohpin.material.entity.SourcePath;
import com.ohpin.question.entity.Point;
import com.ohpin.shared.domain.Rules;
import java.util.*;
import org.junit.jupiter.api.Test;

class DomainRulesTest {
  private final UUID owner = UUID.randomUUID();

  @Test
  void optionalAuthorNameIsTrimmedAndBlankMeansAnonymous() {
    assertThat(Rules.optionalText(null, "Author name", 20)).isNull();
    assertThat(Rules.optionalText("   ", "Author name", 20)).isNull();
    assertThat(Rules.optionalText("  민찬  ", "Author name", 20)).isEqualTo("민찬");
    assertThat(Rules.optionalText("가".repeat(20), "Author name", 20)).hasSize(20);
    assertThat(Rules.optionalText("😀".repeat(20), "Author name", 20)).hasSize(40);
    assertThatThrownBy(() -> Rules.optionalText("가".repeat(21), "Author name", 20))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Rules.optionalText("😀".repeat(21), "Author name", 20))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void folderUsesUnicodeCodePointsAndTrims() {
    var folder = new CreateFolderRequest("  강의  ", 5, "other", "  정규 수업  ").toEntity();
    assertThat(folder.name()).isEqualTo("강의");
    assertThat(folder.purpose()).isEqualTo("other");
    assertThat(folder.purposeLabel()).isEqualTo("정규 수업");
    assertThat(new Folder("교육", 0, "education", "ignored").purposeLabel()).isNull();
    assertThat(new Folder("기타", 0, "other", " ").purposeLabel()).isNull();
    assertThat(new Folder("😀".repeat(80), 0, "qa", null).name()).hasSize(160);
    assertThatThrownBy(() -> new Folder("😀".repeat(81), 0, "qa", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Folder(" ", 0, "qa", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new Folder("강의", 9, "qa", null).colorIndex()).isEqualTo(9);
    for (Integer invalid : new Integer[] {10, -1, null}) {
      assertThatThrownBy(() -> new Folder("강의", invalid, "qa", null))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("Invalid folder color");
    }
    assertThatThrownBy(() -> new Folder("강의", 0, "class", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Folder("강의", 0, "other", "가".repeat(41)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void folderCreationDefaultsOnlyNullPurposeAndDiscardsNonOtherLabels() {
    assertThat(new CreateFolderRequest("강의", 2, null, "ignored").toEntity())
        .isEqualTo(new Folder("강의", 2, "none", null));
    assertThat(new CreateFolderRequest("강의", 2, "none", "ignored").toEntity().purposeLabel())
        .isNull();
    assertThatThrownBy(() -> new CreateFolderRequest("강의", 2, "", null).toEntity())
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void folderPatchUpdatesOnlySentFieldsAndClearsLabelsForBuiltInPurposes() {
    assertThat(new UpdateFolderRequest(null, "none", null).toFields())
        .containsExactly(entry("purpose", "none"), entry("purpose_label", null));
    assertThat(new UpdateFolderRequest("  새 이름  ", null, null).toFields())
        .containsExactly(entry("name", "새 이름"));
    assertThat(new UpdateFolderRequest(null, "education", "ignored").toFields())
        .containsEntry("purpose", "education")
        .containsEntry("purpose_label", null);
    assertThat(new UpdateFolderRequest(null, "other", "  워크숍  ").toFields())
        .containsEntry("purpose", "other")
        .containsEntry("purpose_label", "워크숍");
    assertThatThrownBy(() -> new UpdateFolderRequest(null, null, null).toFields())
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void pointRejectsNonFiniteAndOutOfRangeCoordinates() {
    assertThat(new Point(0.0, 1.0).y()).isEqualTo(1);
    for (Double x : new Double[] {null, Double.NaN, Double.POSITIVE_INFINITY, -0.01, 1.01}) {
      assertThatThrownBy(() -> new Point(x, 0.5)).isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void newMaterialsDefaultToBeforeAndRejectOtherInitialStatuses() {
    var categories =
        Map.<String, Object>of(
            "concept", Map.of("label", "", "enabled", true, "archived", false));
    var slide = new Material.SlideDraft(UUID.randomUUID(), 0, null, 0);
    var request =
        new CreateMaterialRequest(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            "Lecture",
            "lecture.pdf",
            owner + "/lecture.pdf",
            "ABC123",
            null,
            0,
            true,
            true,
            true,
            "bottom-right",
            categories,
            List.of(slide));
    assertThat(request.toEntity().status()).isEqualTo("before");

    assertThatThrownBy(
            () ->
                new CreateMaterialRequest(
                        request.id(),
                        request.courseId(),
                        request.materialId(),
                        request.materialVersionId(),
                        request.folderId(),
                        request.title(),
                        request.fileName(),
                        request.sourcePath(),
                        request.code(),
                        "live",
                        request.currentSlide(),
                        request.presentationInteractions(),
                        request.showQuestionPins(),
                        request.showPresentationQr(),
                        request.presentationQrPosition(),
                        request.questionCategories(),
                        request.slides())
                    .toEntity())
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void sourcePathMustBeOwnedAndCannotEscape() {
    assertThat(SourcePath.validate(owner, owner + "/upload/source.pptx", "자료.PPTX"))
        .endsWith(".pptx");
    for (String path :
        new String[] {
          "other/source.pdf",
          owner + "/../source.pdf",
          owner + "/%2e%2e/source.pdf",
          owner + "//source.pdf",
          owner + "/a\\source.pdf"
        }) {
      assertThatThrownBy(() -> SourcePath.validate(owner, path, "source.pdf"))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> SourcePath.validate(owner, owner + "/x.pdf", "x.pptx"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
