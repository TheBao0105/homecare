package com.homcare.homcare.catalog;

import java.util.UUID;
import com.homcare.homcare.account.AddressService;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class BookingSelectionService {
    public record Selection(@NotNull UUID serviceId, @NotNull UUID addressId, @NotNull @Min(0) Integer revision) {}
    public record Handoff(CatalogService.Offering service, AddressService.Address address) {}
    private final CatalogService catalog;
    private final AddressService addresses;

    BookingSelectionService(CatalogService catalog, AddressService addresses) {
        this.catalog = catalog;
        this.addresses = addresses;
    }

    @Transactional(readOnly = true)
    public Handoff verify(String customerId, Selection choice) {
        var address = addresses.serviceableAddress(customerId, choice.addressId());
        var service = catalog.activeOffering(choice.serviceId());
        if (service.revision() != choice.revision()) {
            var error = new ResponseStatusException(HttpStatus.CONFLICT, "Dịch vụ đã thay đổi. Vui lòng xác nhận lại giá và thời lượng.");
            error.getBody().setProperty("service", service);
            throw error;
        }
        return new Handoff(service, address);
    }
}
