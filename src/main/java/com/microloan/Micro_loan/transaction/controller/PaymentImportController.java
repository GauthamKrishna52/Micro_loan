package com.microloan.Micro_loan.transaction.controller;

import com.microloan.Micro_loan.transaction.dto.MoneyTransactionResponse;
import com.microloan.Micro_loan.transaction.dto.PaymentImportPreview;
import com.microloan.Micro_loan.transaction.dto.PaymentImportRequest;
import com.microloan.Micro_loan.transaction.service.PaymentImportService;
import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/transactions/import")
public class PaymentImportController {
    private final PaymentImportService imports;

    public PaymentImportController(PaymentImportService imports) {
        this.imports = imports;
    }

    @PostMapping("/preview")
    public PaymentImportPreview preview(Principal actor, @Valid @RequestBody PaymentImportRequest input) {
        return imports.preview(actor.getName(), input);
    }

    @PostMapping
    public MoneyTransactionResponse submit(Principal actor, @Valid @RequestBody PaymentImportRequest input) {
        return MoneyTransactionResponse.from(imports.submit(actor.getName(), input));
    }
}
