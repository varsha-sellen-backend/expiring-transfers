package com.varshasellen.transfers.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

public record CreateTransferRequest(
        @NotNull @Size(min = 1, max = 20) List<@Valid @NotNull FileSpec> files,
        @Min(1) @Max(30) Integer expiresInDays,
        @Min(1) @Max(100) Integer downloadLimit) {

    public record FileSpec(
            @NotBlank @Size(max = 255) String name,
            @Positive long sizeBytes,
            @Size(max = 127) String contentType) {
    }
}
