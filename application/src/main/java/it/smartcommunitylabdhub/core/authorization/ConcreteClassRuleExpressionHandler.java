/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.core.authorization;

import it.smartcommunitylabdhub.commons.Keys;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.Expression;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.core.Authentication;
import org.springframework.util.ClassUtils;

/**
 * Spring's method security expression handler, plus the variable used by {@link Keys#CONCRETE_CLASS_RULE}.
 *
 * Spring looks for a class-level {@code @PreAuthorize} from the class declaring the method: methods inherited from a
 * base class get the rule of the base class, not of the concrete one. Base classes carry
 * {@code @PreAuthorize(Keys.CONCRETE_CLASS_RULE)}, which evaluates the closest class-level rule starting from the
 * concrete class serving the call, in the same context (arguments, beans, authentication). Lookup and evaluation stay
 * Spring's: the delegated rule returns a Boolean or an AuthorizationResult as any other expression. A concrete class
 * without a rule of its own gets a denial.
 *
 * The root of expressions is {@link CoreMethodSecurityExpressionRoot}: Spring's functions plus {@code hasScope}.
 */
public class ConcreteClassRuleExpressionHandler extends DefaultMethodSecurityExpressionHandler {

    private final Map<Class<?>, Optional<Expression>> rules = new ConcurrentHashMap<>();

    @Override
    public EvaluationContext createEvaluationContext(Supplier<Authentication> authentication, MethodInvocation mi) {
        EvaluationContext ctx = super.createEvaluationContext(authentication, mi);

        //replace Spring's root (built privately) with ours, configured the same way
        CoreMethodSecurityExpressionRoot root = new CoreMethodSecurityExpressionRoot(authentication, mi);
        root.setPermissionEvaluator(getPermissionEvaluator());
        root.setTrustResolver(getTrustResolver());
        root.setRoleHierarchy(getRoleHierarchy());
        root.setDefaultRolePrefix(getDefaultRolePrefix());
        ((StandardEvaluationContext) ctx).setRootObject(root);

        ctx.setVariable(Keys.CONCRETE_CLASS_RULE_VARIABLE, new ConcreteClassRule(ctx, mi));
        return ctx;
    }

    private Optional<Expression> rule(Class<?> concrete) {
        return rules.computeIfAbsent(concrete, c -> {
            PreAuthorize rule = AnnotatedElementUtils.findMergedAnnotation(c, PreAuthorize.class);
            //the closest rule is the delegation itself: the concrete class has none
            if (rule == null || Keys.CONCRETE_CLASS_RULE.equals(rule.value())) {
                return Optional.empty();
            }
            return Optional.of(getExpressionParser().parseExpression(rule.value()));
        });
    }

    /**
     * The rule of the concrete class serving the invocation, evaluated in the context of the invocation.
     */
    public final class ConcreteClassRule {

        private final EvaluationContext ctx;
        private final MethodInvocation mi;

        ConcreteClassRule(EvaluationContext ctx, MethodInvocation mi) {
            this.ctx = ctx;
            this.mi = mi;
        }

        public Object evaluate() {
            Optional<Expression> rule = mi.getThis() == null
                ? Optional.empty()
                : rule(ClassUtils.getUserClass(AopUtils.getTargetClass(mi.getThis())));

            //Spring maps the result (Boolean or AuthorizationResult) as for any other expression
            return rule.map(e -> e.getValue(ctx)).orElseGet(() -> new AuthorizationDecision(false));
        }
    }
}
