/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.authorization;

import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.utils.ScopeUtils;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.expression.SecurityExpressionRoot;
import org.springframework.security.access.expression.method.MethodSecurityExpressionOperations;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

/**
 * Root of method security expressions: Spring's functions, plus {@code hasScope}.
 *
 * {@code hasScope('<base>')} requires {@code <base>:read} on a read method and {@code <base>:write} on any other, accepting every scope covering it ({@link ScopeUtils#covers}): {@code api} or
 * {@code api:read} or {@code api:write} on a read, {@code api} or {@code api:write} otherwise. A derived scope
 * ({@code hasScope('mcp:write')}) is required as given. Scopes are the {@code SCOPE_*} authorities set at the boundary.
 *
 * A method is a read when the mapping of the method serving the call (the most specific of the concrete class) allows
 * only safe HTTP methods (GET, HEAD, OPTIONS); anything else (no mapping, no method, any unsafe method) is a write.
 * Evaluated only by {@code hasScope}, cached per method.
 */
public class CoreMethodSecurityExpressionRoot
    extends SecurityExpressionRoot
    implements MethodSecurityExpressionOperations {

    private static final Set<RequestMethod> SAFE_METHODS = EnumSet.of(
        RequestMethod.GET,
        RequestMethod.HEAD,
        RequestMethod.OPTIONS
    );
    private static final Map<Method, Boolean> READS = new ConcurrentHashMap<>();

    private final MethodInvocation invocation;

    private Object filterObject;
    private Object returnObject;

    public CoreMethodSecurityExpressionRoot(Supplier<Authentication> authentication, MethodInvocation invocation) {
        super(authentication);
        this.invocation = invocation;
    }

    public boolean hasScope(String scope) {
        if (!StringUtils.hasText(scope)) {
            return false;
        }

        String required = ScopeUtils.isDerived(scope)
            ? scope
            : scope + ScopeUtils.SEPARATOR + (isRead() ? ScopeUtils.READ : ScopeUtils.WRITE);

        Authentication auth = getAuthentication();
        if (auth == null || auth.getAuthorities() == null) {
            return false;
        }

        Set<String> granted = auth
            .getAuthorities()
            .stream()
            .map(GrantedAuthority::getAuthority)
            .filter(a -> a != null && a.startsWith(UserAuthentication.SCOPE_PREFIX))
            .map(a -> a.substring(UserAuthentication.SCOPE_PREFIX.length()))
            .collect(Collectors.toSet());

        return ScopeUtils.covers(granted, required);
    }

    private boolean isRead() {
        Object target = invocation.getThis();
        Method method = target == null
            ? invocation.getMethod()
            : AopUtils.getMostSpecificMethod(
                invocation.getMethod(),
                ClassUtils.getUserClass(AopUtils.getTargetClass(target))
            );

        return READS.computeIfAbsent(method, m -> {
            RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
            return (
                mapping != null &&
                mapping.method().length > 0 &&
                Arrays.stream(mapping.method()).allMatch(SAFE_METHODS::contains)
            );
        });
    }

    @Override
    public void setFilterObject(Object filterObject) {
        this.filterObject = filterObject;
    }

    @Override
    public Object getFilterObject() {
        return filterObject;
    }

    @Override
    public void setReturnObject(Object returnObject) {
        this.returnObject = returnObject;
    }

    @Override
    public Object getReturnObject() {
        return returnObject;
    }

    @Override
    public Object getThis() {
        return invocation.getThis();
    }
}
