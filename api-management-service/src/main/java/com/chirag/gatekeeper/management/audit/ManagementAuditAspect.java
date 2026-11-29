package com.chirag.gatekeeper.management.audit;

import com.chirag.gatekeeper.management.dto.requestDto.OrganizationRequest;
import com.chirag.gatekeeper.management.dto.requestDto.RouteRequest;
import com.chirag.gatekeeper.management.dto.requestDto.RouteStatusRequest;
import com.chirag.gatekeeper.management.dto.responseDto.OrganizationResponse;
import com.chirag.gatekeeper.management.dto.responseDto.RouteResponse;
import com.chirag.gatekeeper.management.dto.responseDto.TenantAdminResponse;
import com.chirag.gatekeeper.management.exception.ApiException;
import com.chirag.gatekeeper.management.service.AuditService;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.UndeclaredThrowableException;
import java.util.concurrent.TimeUnit;

@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class ManagementAuditAspect {

    private static final Logger LOG = LoggerFactory.getLogger(ManagementAuditAspect.class);

    private final AuditService auditService;
    private final TransactionTemplate transaction;

    public ManagementAuditAspect(AuditService auditService, PlatformTransactionManager transactionManager) {
        this.auditService = auditService;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Around("@annotation(audited)")
    public Object audit(ProceedingJoinPoint operation, Audited audited) throws Throwable {
        long startedAt = System.nanoTime();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String actor = authentication == null ? "system" : authentication.getName();
        String correlationId = correlationId();
        Object[] args = operation.getArgs();
        String action = action(audited, args);

        try {
            return transaction.execute(status -> {
                Object result = proceed(operation);
                Target target = successfulTarget(result);
                auditService.record(event(actor, action, audited, correlationId, startedAt,
                        target, "SUCCESS", target.details()));
                return result;
            });
        }
        catch (RuntimeException failure) {
            Throwable cause = failure instanceof UndeclaredThrowableException wrapper
                    ? wrapper.getUndeclaredThrowable() : failure;
            String details = cause instanceof ApiException apiError
                    ? "HTTP " + apiError.getStatus().value() : cause.getClass().getSimpleName();
            try {
                auditService.recordFailure(event(actor, action, audited, correlationId, startedAt,
                        failedTarget(audited, args, authentication), "FAILURE", details));
            }
            catch (RuntimeException auditFailure) {
                LOG.error("Failed to persist audit failure for action {}", action, auditFailure);
            }
            throw cause;
        }
    }

    private Object proceed(ProceedingJoinPoint operation) {
        try {
            return operation.proceed();
        }
        catch (RuntimeException | Error failure) {
            throw failure;
        }
        catch (Throwable checked) {
            throw new UndeclaredThrowableException(checked);
        }
    }

    private AuditService.Entry event(String actor, String action, Audited audited, String correlationId,
                                     long startedAt, Target target, String result, String details) {
        return new AuditService.Entry(target.organizationId(), actor, action, audited.resource().name(),
                target.resourceId(), correlationId, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
                result, details);
    }

    private Target successfulTarget(Object result) {
        return switch (result) {
            case OrganizationResponse organization -> new Target(organization.getId(), organization.getId().toString(),
                    "Organization status " + organization.getStatus());
            case TenantAdminResponse admin -> new Target(admin.getOrganizationId(), admin.getId().toString(), null);
            case RouteResponse route -> new Target(route.getOrganizationId(), route.getRouteId(),
                    "Route configuration version " + route.getConfigurationVersion());
            default -> throw new IllegalStateException("Audited mutation must return its resource");
        };
    }

    private Target failedTarget(Audited audited, Object[] args, Authentication authentication) {
        Long id = args.length > 0 && args[0] instanceof Long identifier ? identifier : null;
        Long organizationId = null;
        if (authentication instanceof JwtAuthenticationToken jwt
                && jwt.getToken().getClaim("organizationId") instanceof Number tenantId) {
            organizationId = tenantId.longValue();
        }
        else if (audited.resource() != Audited.Resource.API_ROUTE) {
            organizationId = id;
        }

        String resourceId = id == null ? "unresolved" : id.toString();
        if (args.length > 0 && args[0] instanceof RouteRequest request) {
            resourceId = request.getRouteId();
        }
        else if (args.length > 0 && args[0] instanceof OrganizationRequest request) {
            resourceId = request.getSlug();
        }
        else if (id == null && audited.resource() == Audited.Resource.ORGANIZATION && organizationId != null) {
            resourceId = organizationId.toString();
        }
        return new Target(organizationId, resourceId, null);
    }

    private String action(Audited audited, Object[] args) {
        if (args.length > 1 && args[1] instanceof RouteStatusRequest request && request.getActive() != null) {
            return request.getActive() ? "ACTIVATE_ROUTE" : "DEACTIVATE_ROUTE";
        }
        return audited.action();
    }

    private String correlationId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest().getHeader("X-Correlation-ID");
        }
        return null;
    }

    private record Target(Long organizationId, String resourceId, String details) {}
}
