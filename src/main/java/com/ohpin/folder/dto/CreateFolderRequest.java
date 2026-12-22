package com.ohpin.folder.dto;

import com.ohpin.folder.entity.Folder;
import io.swagger.v3.oas.annotations.media.Schema;

public record CreateFolderRequest(
        String name,
        Integer colorIndex,
        @Schema(
            description = "Omitted or null defaults to none, which skips purpose-specific AI instructions.",
            defaultValue = "none",
            allowableValues = {"none", "qa", "feedback", "education", "brainstorming", "other"},
            nullable = true)
        String purpose,
        @Schema(nullable = true, description = "Only for other. Use 1–40 characters after trimming. Blank means null.")
        String purposeLabel) {
    public Folder toEntity() {
        return new Folder(name, colorIndex, purpose == null ? "none" : purpose, purposeLabel);
    }
}
