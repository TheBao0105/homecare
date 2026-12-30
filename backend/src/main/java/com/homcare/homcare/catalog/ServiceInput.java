package com.homcare.homcare.catalog;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

record ServiceInput(
        @NotBlank @Size(max = 32) String categoryCode,
        @NotBlank @Size(max = 120) String name,
        @NotBlank @Size(max = 1500) String description,
        @NotNull @Min(0) @Max(1_000_000_000) Long priceVnd,
        @NotNull @Min(15) @Max(480) Integer durationMinutes,
        @NotNull Boolean active, @Size(max = 50) String unit, @Min(0) Integer revision,
        Boolean requiresQuote, @Min(15) @Max(480) Integer repairMinutes,
        Boolean requiresPhotos, Boolean autoAssign, @Min(0) @Max(3650) Integer warrantyDays,
        @Size(max = 300) String warrantyScope) {}
