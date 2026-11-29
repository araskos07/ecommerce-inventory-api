package com.araskos.ecommerce.settings;

import com.araskos.ecommerce.audit.AuditService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Service
@RequiredArgsConstructor
public class SettingsService {

    private static final String PURCHASE = "approval.purchase.threshold";
    private static final String ADJUSTMENT = "approval.stock-adjustment.threshold";
    private static final String CANCEL = "approval.order-cancel.required";

    private final AppSettingRepository repository;
    private final AuditService auditService;

    @Transactional(readOnly = true)
    public ApprovalRules approvalRules() {
        ApprovalRules d = ApprovalRules.DEFAULTS;
        return new ApprovalRules(
                repository.findById(PURCHASE).map(s -> new BigDecimal(s.getValue())).orElse(d.purchaseThreshold()),
                repository.findById(ADJUSTMENT).map(s -> Integer.parseInt(s.getValue())).orElse(d.stockAdjustmentThreshold()),
                repository.findById(CANCEL).map(s -> Boolean.parseBoolean(s.getValue())).orElse(d.orderCancelNeedsApproval()));
    }

    @Transactional
    public ApprovalRules update(@Valid RulesRequest request) {
        ApprovalRules before = approvalRules();
        save(PURCHASE, request.purchaseThreshold().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
        save(ADJUSTMENT, String.valueOf(request.stockAdjustmentThreshold()));
        save(CANCEL, String.valueOf(request.orderCancelNeedsApproval()));
        ApprovalRules after = approvalRules();
        auditService.record("settings.update", "Settings", null,
                "Approval rules changed from %s to %s".formatted(describe(before), describe(after)));
        return after;
    }

    private void save(String key, String value) {
        AppSetting setting = repository.findById(key).orElseGet(() -> {
            AppSetting s = new AppSetting();
            s.setKey(key);
            return s;
        });
        setting.setValue(value);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        setting.setUpdatedBy(auth != null && auth.getPrincipal() instanceof Jwt jwt
                ? String.valueOf(jwt.getClaims().get("name")) : "System");
        repository.save(setting);
    }

    private static String describe(ApprovalRules r) {
        return "[purchases > €%s, adjustments > %d units, cancellations %s]".formatted(
                r.purchaseThreshold(), r.stockAdjustmentThreshold(), r.orderCancelNeedsApproval() ? "need approval" : "free");
    }

    public record RulesRequest(
            @NotNull @DecimalMin(value = "0.00", message = "Threshold cannot be negative") BigDecimal purchaseThreshold,
            @NotNull @Min(value = 0, message = "Threshold cannot be negative") @Max(10000) Integer stockAdjustmentThreshold,
            @NotNull Boolean orderCancelNeedsApproval) {
    }
}
