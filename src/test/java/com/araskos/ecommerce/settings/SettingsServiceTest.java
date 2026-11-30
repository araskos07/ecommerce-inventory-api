package com.araskos.ecommerce.settings;

import com.araskos.ecommerce.audit.AuditService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SettingsServiceTest {

    private final AppSettingRepository repository = mock(AppSettingRepository.class);
    private final SettingsService service = new SettingsService(repository, mock(AuditService.class));

    @Test
    void corruptStoredValuesFallBackToTheirDefaults() {
        stored("approval.purchase.threshold", "bad\r\nvalue");
        stored("approval.stock-adjustment.threshold", "999999999999999999999");
        stored("approval.order-cancel.required", "invalid");
        stored("approval.cumulative.enabled", "yes");

        assertThat(service.approvalRules()).isEqualTo(ApprovalRules.DEFAULTS);
    }

    @Test
    void validStoredValuesRemainUnchanged() {
        stored("approval.purchase.threshold", "123.45");
        stored("approval.stock-adjustment.threshold", "27");
        stored("approval.order-cancel.required", "false");
        stored("approval.cumulative.enabled", "FALSE");

        assertThat(service.approvalRules()).isEqualTo(new ApprovalRules(new BigDecimal("123.45"), 27, false, false));
    }

    @Test
    void missingStoredValuesUseDefaults() {
        assertThat(service.approvalRules()).isEqualTo(ApprovalRules.DEFAULTS);
    }

    @Test
    void cumulativeTotalsAreOnByDefault() {
        assertThat(ApprovalRules.DEFAULTS.cumulativeThresholds()).isTrue();
    }

    @Test
    void anUpdateWithoutTheCumulativeSwitchLeavesItAsItIs() {
        stored("approval.cumulative.enabled", "false");

        service.update(new SettingsService.RulesRequest(new BigDecimal("100"), 5, true));

        verify(repository, never()).save(argThat(s -> s.getKey().equals("approval.cumulative.enabled")));
        verify(repository).save(argThat(s -> s.getKey().equals("approval.order-cancel.required") && s.getValue().equals("true")));
    }

    @Test
    void anUpdateStoresTheCumulativeSwitch() {
        service.update(new SettingsService.RulesRequest(new BigDecimal("100"), 5, true, false));

        verify(repository).save(argThat(s -> s.getKey().equals("approval.cumulative.enabled") && s.getValue().equals("false")));
    }

    private void stored(String key, String value) {
        AppSetting setting = new AppSetting();
        setting.setKey(key);
        setting.setValue(value);
        when(repository.findById(key)).thenReturn(Optional.of(setting));
    }
}
