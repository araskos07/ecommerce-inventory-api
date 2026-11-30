package com.araskos.ecommerce.settings;

import com.araskos.ecommerce.audit.AuditService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SettingsServiceTest {

    private final AppSettingRepository repository = mock(AppSettingRepository.class);
    private final SettingsService service = new SettingsService(repository, mock(AuditService.class));

    @Test
    void corruptStoredValuesFallBackToTheirDefaults() {
        stored("approval.purchase.threshold", "bad\r\nvalue");
        stored("approval.stock-adjustment.threshold", "999999999999999999999");
        stored("approval.order-cancel.required", "invalid");

        assertThat(service.approvalRules()).isEqualTo(ApprovalRules.DEFAULTS);
    }

    @Test
    void validStoredValuesRemainUnchanged() {
        stored("approval.purchase.threshold", "123.45");
        stored("approval.stock-adjustment.threshold", "27");
        stored("approval.order-cancel.required", "false");

        assertThat(service.approvalRules()).isEqualTo(new ApprovalRules(new BigDecimal("123.45"), 27, false));
    }

    @Test
    void missingStoredValuesUseDefaults() {
        assertThat(service.approvalRules()).isEqualTo(ApprovalRules.DEFAULTS);
    }

    private void stored(String key, String value) {
        AppSetting setting = new AppSetting();
        setting.setKey(key);
        setting.setValue(value);
        when(repository.findById(key)).thenReturn(Optional.of(setting));
    }
}
