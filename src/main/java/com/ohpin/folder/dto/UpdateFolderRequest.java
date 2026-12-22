package com.ohpin.folder.dto;

import com.ohpin.folder.entity.Folder;
import com.ohpin.shared.domain.Rules;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.LinkedHashMap;
import java.util.Map;

public record UpdateFolderRequest(
    String name,
    @Schema(
        description = "Omitted or null keeps the current purpose. Use none to clear the selection."
            + " Setting any purpose except other also clears purpose_label.",
        allowableValues = {"none", "qa", "feedback", "education", "brainstorming", "other"},
        nullable = true)
    String purpose,
    @Schema(nullable = true, description = "Only for other. Use 1–40 characters after trimming. Blank means null.")
    String purposeLabel) {
  public Map<String, Object> toFields() {
    var fields = new LinkedHashMap<String, Object>();
    if (name != null) fields.put("name", Rules.text(name, "Folder name", 1, 80));
    if (purpose != null) {
      String normalizedPurpose = Folder.validatePurpose(purpose);
      fields.put("purpose", normalizedPurpose);
      if (!"other".equals(normalizedPurpose)) fields.put("purpose_label", null);
      else if (purposeLabel != null)
        fields.put("purpose_label", Folder.normalizePurposeLabel(purposeLabel));
    } else if (purposeLabel != null) {
      fields.put("purpose_label", Folder.normalizePurposeLabel(purposeLabel));
    }
    Rules.check(!fields.isEmpty(), "Folder update is required");
    return fields;
  }
}
