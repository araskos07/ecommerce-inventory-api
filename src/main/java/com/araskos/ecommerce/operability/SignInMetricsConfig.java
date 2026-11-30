package com.araskos.ecommerce.operability;

import com.araskos.ecommerce.session.SignInAttempt;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.lang.reflect.Method;
import java.util.Locale;

/** Observes existing recording calls without changing the sign-in or session implementation. */
@Configuration
public class SignInMetricsConfig {
    @Bean
    public Advisor signInMetricsAdvisor(org.springframework.beans.factory.ObjectProvider<OperationalMetrics> provider) {
        var pointcut = new StaticMethodMatcherPointcut() {
            @Override public boolean matches(Method method, Class<?> targetClass) {
                return com.araskos.ecommerce.session.SessionService.class.isAssignableFrom(targetClass)
                        && (method.getName().equals("recordAttempt") || method.getName().equals("recordLocked"));
            }
        };
        return new DefaultPointcutAdvisor(pointcut, (MethodInterceptor) invocation -> {
            OperationalMetrics metrics = provider.getObject();
            if (invocation.getMethod().getName().equals("recordLocked")) {
                metrics.refusedSignIn("locked");
            } else {
                var reason = (SignInAttempt.Result) invocation.getArguments()[2];
                if (reason != SignInAttempt.Result.SUCCESS) {
                    metrics.refusedSignIn(reason.name().toLowerCase(Locale.ROOT));
                }
            }
            return invocation.proceed();
        });
    }
}
