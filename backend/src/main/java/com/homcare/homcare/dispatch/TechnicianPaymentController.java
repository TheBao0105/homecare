package com.homcare.homcare.dispatch;

import com.homcare.homcare.account.AccountService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TechnicianPaymentController {
    private final DispatchService dispatch;

    TechnicianPaymentController(DispatchService dispatch) {
        this.dispatch = dispatch;
    }

    @PostMapping("/api/technician/jobs/{id}/payment")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void collect(@AuthenticationPrincipal AccountService.Login technician, @PathVariable String id) {
        dispatch.collectForJob(id, technician.accountId());
    }
}
