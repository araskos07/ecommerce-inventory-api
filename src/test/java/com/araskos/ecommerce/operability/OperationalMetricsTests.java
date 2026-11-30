package com.araskos.ecommerce.operability;

import com.araskos.ecommerce.approval.*;
import com.araskos.ecommerce.common.*;
import com.araskos.ecommerce.session.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class OperationalMetricsTests {
    @Test void gaugeSamplesCurrentPendingCountAndCountersUseBoundedReasons() {
        var registry = new SimpleMeterRegistry();
        var approvals = mock(ApprovalRequestRepository.class);
        when(approvals.countByStatus(ApprovalStatus.PENDING)).thenReturn(3L, 1L);
        var metrics = new OperationalMetrics(registry, approvals);
        assertThat(registry.get("depotly.approvals.pending").gauge().value()).isEqualTo(3);
        assertThat(registry.get("depotly.approvals.pending").gauge().value()).isEqualTo(1);
        metrics.assistantCall(); metrics.assistantRefusal("blocked");
        assertThat(registry.get("depotly.assistant.calls").counter().count()).isEqualTo(1);
        assertThat(registry.get("depotly.assistant.refusals").tag("reason", "blocked").counter().count()).isEqualTo(1);

        var handler = new GlobalExceptionHandler();
        ReflectionTestUtils.setField(handler, "metrics", metrics);
        handler.handleConcurrentChange(); handler.handleIntegrity();
        handler.handleDuplicate(new DuplicateResourceException("duplicate"));
        handler.handleBusiness(new BusinessException("conflict"));
        handler.handleUnexpected(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT));
        handler.handleBadRequest(new IllegalArgumentException("invalid"));
        assertThat(registry.get("depotly.http.conflicts").counter().count()).isEqualTo(5);
    }

    @Test void existingSessionRecordingCallsCountEachRefusalAndIgnoreSuccess() {
        var registry = new SimpleMeterRegistry();
        var metrics = new OperationalMetrics(registry, mock(ApprovalRequestRepository.class));
        var beans = new StaticListableBeanFactory(); beans.addBean("metrics", metrics);
        var proxy = new ProxyFactory(mock(SessionService.class));
        proxy.setProxyTargetClass(true);
        proxy.addAdvisor(new SignInMetricsConfig().signInMetricsAdvisor(beans.getBeanProvider(OperationalMetrics.class)));
        var sessions = (SessionService) proxy.getProxy();
        for (var reason : SignInAttempt.Result.values()) sessions.recordAttempt("", null, reason, null);
        sessions.recordLocked("", null, "window", null);
        assertThat(registry.get("depotly.signins.refused").tag("reason", "wrong_password").counter().count()).isEqualTo(1);
        assertThat(registry.get("depotly.signins.refused").tag("reason", "unknown_account").counter().count()).isEqualTo(1);
        assertThat(registry.get("depotly.signins.refused").tag("reason", "not_staff").counter().count()).isEqualTo(1);
        assertThat(registry.get("depotly.signins.refused").tag("reason", "locked").counter().count()).isEqualTo(2);
        assertThat(registry.find("depotly.signins.refused").tag("reason", "success").counter()).isNull();
    }

    @Test void rejectsManagementOnThePublicPort() {
        var env = new org.springframework.mock.env.MockEnvironment()
                .withProperty("server.port", "8080").withProperty("management.server.port", "8080");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new OperabilityConfig(env))
                .isInstanceOf(IllegalStateException.class);
    }
}
