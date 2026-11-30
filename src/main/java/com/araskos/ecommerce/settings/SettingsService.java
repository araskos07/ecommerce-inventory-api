package com.araskos.ecommerce.settings;

import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.common.LogSanitizer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.function.Function;

@Service
@Slf4j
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
                read(PURCHASE, BigDecimal::new, d.purchaseThreshold()),
                read(ADJUSTMENT, Integer::parseInt, d.stockAdjustmentThreshold()),
                read(CANCEL, value -> {
                    if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
                        throw new IllegalArgumentException("Invalid boolean setting");
                    }
                    return Boolean.parseBoolean(value);
                }, d.orderCancelNeedsApproval()));
    }

    private <T> T read(String key, Function<String, T> parser, T fallback) {
        return repository.findById(key).map(setting -> {
            try {
                return parser.apply(setting.getValue());
            } catch (IllegalArgumentException ex) {
                log.warn("Invalid stored setting {}={}, using default", key, LogSanitizer.sanitize(setting.getValue()));
                return fallback;
            }
        }).orElse(fallback);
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
