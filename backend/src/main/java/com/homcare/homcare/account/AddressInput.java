package com.homcare.homcare.account;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

record AddressInput(
        @NotNull UUID areaId,
        @NotBlank @Size(max = 60) String label,
        @NotBlank @Size(max = 250) String streetAddress) {}
