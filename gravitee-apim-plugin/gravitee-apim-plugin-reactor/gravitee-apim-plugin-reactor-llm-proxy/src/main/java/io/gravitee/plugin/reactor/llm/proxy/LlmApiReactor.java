/*
 * Copyright © 2015 The Gravitee team (http://gravitee.io)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.gravitee.plugin.reactor.llm.proxy;

import static io.gravitee.gateway.handlers.api.ApiReactorHandlerFactory.REPORTERS_LOGGING_EXCLUDED_RESPONSE_TYPES_PROPERTY;
import static io.gravitee.gateway.handlers.api.ApiReactorHandlerFactory.REPORTERS_LOGGING_MAX_SIZE_PROPERTY;
import static io.gravitee.gateway.reactive.api.ExecutionPhase.REQUEST;
import static io.gravitee.gateway.reactive.api.ExecutionPhase.RESPONSE;
import static io.gravitee.gateway.reactive.api.context.ContextAttributes.ATTR_CONTEXT_PATH;
import static io.gravitee.gateway.reactive.api.context.ContextAttributes.ATTR_REQUEST_METHOD;
import static io.gravitee.gateway.reactive.api.context.InternalContextAttributes.ATTR_INTERNAL_INVOKER;
import static io.gravitee.gateway.reactive.api.context.InternalContextAttributes.ATTR_INTERNAL_INVOKER_SKIP;
import static io.gravitee.gateway.reactive.api.context.InternalContextAttributes.ATTR_INTERNAL_SERVER_ID;
import static io.gravitee.gateway.reactive.core.v4.entrypoint.DefaultEntrypointConnectorResolver.ATTR_INTERNAL_ENTRYPOINT_CONNECTOR_RESOLVER;
import static io.gravitee.gateway.reactive.handlers.api.v4.DefaultApiReactor.API_VALIDATE_SUBSCRIPTION_PROPERTY;
import static java.lang.Boolean.TRUE;

import io.gravitee.common.component.Lifecycle;
import io.gravitee.common.event.EventManager;
import io.gravitee.common.http.HttpStatusCode;
import io.gravitee.definition.model.v4.listener.Listener;
import io.gravitee.definition.model.v4.listener.ListenerType;
import io.gravitee.definition.model.v4.listener.http.HttpListener;
import io.gravitee.el.TemplateVariableProvider;
import io.gravitee.gateway.core.component.ComponentProvider;
import io.gravitee.gateway.env.RequestTimeoutConfiguration;
import io.gravitee.gateway.handlers.accesspoint.manager.AccessPointManager;
import io.gravitee.gateway.opentelemetry.TracingContext;
import io.gravitee.gateway.reactive.api.ComponentType;
import io.gravitee.gateway.reactive.api.ExecutionFailure;
import io.gravitee.gateway.reactive.api.ExecutionPhase;
import io.gravitee.gateway.reactive.api.apiservice.ApiService;
import io.gravitee.gateway.reactive.api.context.DeploymentContext;
import io.gravitee.gateway.reactive.api.context.ExecutionContext;
import io.gravitee.gateway.reactive.api.context.InternalContextAttributes;
import io.gravitee.gateway.reactive.api.hook.ChainHook;
import io.gravitee.gateway.reactive.api.hook.InvokerHook;
import io.gravitee.gateway.reactive.api.invoker.HttpInvoker;
import io.gravitee.gateway.reactive.core.context.ComponentScope;
import io.gravitee.gateway.reactive.core.context.DefaultExecutionContext;
import io.gravitee.gateway.reactive.core.context.HttpExecutionContextInternal;
import io.gravitee.gateway.reactive.core.context.MutableExecutionContext;
import io.gravitee.gateway.reactive.core.context.diagnostic.UnexpectedErrorReporter;
import io.gravitee.gateway.reactive.core.context.interruption.InterruptionHelper;
import io.gravitee.gateway.reactive.core.failover.FailoverInvoker;
import io.gravitee.gateway.reactive.core.hook.HookHelper;
import io.gravitee.gateway.reactive.core.processor.ProcessorChain;
import io.gravitee.gateway.reactive.core.tracing.InvokerTracingHook;
import io.gravitee.gateway.reactive.core.tracing.TracingHook;
import io.gravitee.gateway.reactive.core.v4.analytics.AnalyticsContext;
import io.gravitee.gateway.reactive.core.v4.analytics.AnalyticsUtils;
import io.gravitee.gateway.reactive.core.v4.analytics.LoggingContext;
import io.gravitee.gateway.reactive.core.v4.endpoint.EndpointManager;
import io.gravitee.gateway.reactive.core.v4.entrypoint.DefaultEntrypointConnectorResolver;
import io.gravitee.gateway.reactive.core.v4.invoker.HttpEndpointInvoker;
import io.gravitee.gateway.reactive.handlers.api.adapter.invoker.InvokerAdapter;
import io.gravitee.gateway.reactive.handlers.api.v4.AbstractApiReactor;
import io.gravitee.gateway.reactive.handlers.api.v4.Api;
import io.gravitee.gateway.reactive.handlers.api.v4.CompletableReactorChain;
import io.gravitee.gateway.reactive.handlers.api.v4.analytics.logging.LoggingHook;
import io.gravitee.gateway.reactive.handlers.api.v4.flow.FlowChain;
import io.gravitee.gateway.reactive.handlers.api.v4.flow.FlowChainFactory;
import io.gravitee.gateway.reactive.handlers.api.v4.processor.ApiProcessorChainFactory;
import io.gravitee.gateway.reactive.handlers.api.v4.security.HttpSecurityChain;
import io.gravitee.gateway.reactive.policy.PolicyManager;
import io.gravitee.gateway.reactive.policy.action.PolicyActionExecutor;
import io.gravitee.gateway.reactive.policy.action.PolicyActionType;
import io.gravitee.gateway.reactor.handler.Acceptor;
import io.gravitee.gateway.reactor.handler.HttpAcceptor;
import io.gravitee.gateway.reactor.handler.HttpAcceptorFactory;
import io.gravitee.gateway.reactor.handler.http.AccessPointHttpAcceptor;
import io.gravitee.gateway.report.ReporterService;
import io.gravitee.gateway.report.guard.LogGuardService;
import io.gravitee.gateway.resource.ResourceLifecycleManager;
import io.gravitee.node.api.Node;
import io.gravitee.node.api.configuration.Configuration;
import io.gravitee.node.api.opentelemetry.Span;
import io.gravitee.node.api.opentelemetry.internal.InternalRequest;
import io.gravitee.node.logging.LogEntry;
import io.gravitee.node.logging.LogEntryFactory;
import io.gravitee.plugin.apiservice.ApiServicePluginManager;
import io.gravitee.plugin.entrypoint.EntrypointConnectorPluginManager;
import io.gravitee.reporter.api.v4.metric.Metrics;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.CompletableSource;
import io.reactivex.rxjava3.core.Flowable;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.CustomLog;

/**
 * Runs V4 APIs of type {@code LLM_PROXY}. It goes through the same steps as the default V4 reactor (organization flows,
 * security and plans, API flows, policies, endpoint invocation), and owns the LLM-specific ones: the usage line, written
 * once the response has been sent so that it sees what is only known at the end of a streamed answer.
 * <p>
 * API Products are not supported: an {@code LLM_PROXY} API is never part of one.
 */
@CustomLog
public class LlmApiReactor extends AbstractApiReactor {

    private static final Set<LogEntry<? extends HttpExecutionContextInternal>> DEFAULT_EXECUTION_CONTEXT_LOG_ENTRIES = Set.of(
        LogEntryFactory.cached("serverId", DefaultExecutionContext.class, context -> context.getInternalAttribute(ATTR_INTERNAL_SERVER_ID)),
        LogEntryFactory.refreshable("contextPath", DefaultExecutionContext.class, context -> context.getAttribute(ATTR_CONTEXT_PATH)),
        LogEntryFactory.refreshable("requestMethod", DefaultExecutionContext.class, context ->
            Objects.toString(context.getAttribute(ATTR_REQUEST_METHOD), null)
        )
    );
    private static final String ATTR_INTERNAL_TRACING_REQUEST_SPAN = "analytics.tracing.request.span";
    private static final String ATTR_INTERNAL_TRACING_RESPONSE_SPAN = "analytics.tracing.response.span";

    private final List<ChainHook> processorChainHooks = new ArrayList<>();
    private final ComponentProvider componentProvider;
    private final List<TemplateVariableProvider> ctxTemplateVariableProviders;
    private final DeploymentContext deploymentContext;
    private final PolicyManager policyManager;
    private final ApiServicePluginManager apiServicePluginManager;
    private final EndpointManager endpointManager;
    private final ResourceLifecycleManager resourceLifecycleManager;
    private final AccessPointManager accessPointManager;
    private final EventManager eventManager;
    private final HttpAcceptorFactory httpAcceptorFactory;
    private final LogGuardService logGuardService;
    private final Node node;
    private final ProcessorChain beforeHandleProcessors;
    private final ProcessorChain afterHandleProcessors;
    private final ProcessorChain beforeSecurityChainProcessors;
    private final ProcessorChain beforeApiExecutionProcessors;
    private final ProcessorChain afterApiExecutionProcessors;
    private final ProcessorChain onErrorProcessors;
    private final io.gravitee.gateway.reactive.handlers.api.flow.FlowChain organizationFlowChain;
    private final FlowChain apiPlanFlowChain;
    private final FlowChain apiFlowChain;
    private final FlowChain internalFlowChain;
    private final PolicyActionExecutor endpointRequestActionExecutor;
    private final PolicyActionExecutor entrypointResponseActionExecutor;
    private final PolicyActionExecutor terminateActionExecutor;
    private final boolean validateSubscriptionEnabled;
    private final String loggingExcludedResponseType;
    private final String loggingMaxSize;
    private final LlmUsageProcessor usageProcessor = new LlmUsageProcessor();
    private final TokenLimitInvoker tokenLimitInvoker;

    private volatile HttpSecurityChain httpSecurityChain;
    private AnalyticsContext analyticsContext;
    private List<ApiService> services;
    private List<Acceptor<?>> acceptors;
    private Lifecycle.State lifecycleState;

    public LlmApiReactor(
        final Api api,
        final DeploymentContext deploymentContext,
        final ComponentProvider componentProvider,
        final List<TemplateVariableProvider> ctxTemplateVariableProviders,
        final PolicyManager policyManager,
        final EntrypointConnectorPluginManager entrypointConnectorPluginManager,
        final ApiServicePluginManager apiServicePluginManager,
        final EndpointManager endpointManager,
        final ResourceLifecycleManager resourceLifecycleManager,
        final ApiProcessorChainFactory apiProcessorChainFactory,
        final io.gravitee.gateway.reactive.handlers.api.flow.FlowChainFactory flowChainFactory,
        final FlowChainFactory v4FlowChainFactory,
        final Configuration configuration,
        final Node node,
        final RequestTimeoutConfiguration requestTimeoutConfiguration,
        final ReporterService reporterService,
        final AccessPointManager accessPointManager,
        final EventManager eventManager,
        final HttpAcceptorFactory httpAcceptorFactory,
        final TracingContext tracingContext,
        final LogGuardService logGuardService
    ) {
        super(
            configuration,
            api,
            new DefaultEntrypointConnectorResolver(api.getDefinition(), deploymentContext, entrypointConnectorPluginManager),
            requestTimeoutConfiguration,
            tracingContext
        );
        this.deploymentContext = deploymentContext;
        this.componentProvider = componentProvider;
        this.ctxTemplateVariableProviders = ctxTemplateVariableProviders;
        this.policyManager = policyManager;
        this.apiServicePluginManager = apiServicePluginManager;
        this.endpointManager = endpointManager;
        this.resourceLifecycleManager = resourceLifecycleManager;
        this.accessPointManager = accessPointManager;
        this.eventManager = eventManager;
        this.httpAcceptorFactory = httpAcceptorFactory;
        this.logGuardService = logGuardService;
        this.node = node;

        final TokenLimits tokenLimits = TokenLimits.of(api.getDefinition().getListeners());
        log.info("LLM API {} token limits by plan: {}", api.getId(), tokenLimits.isEmpty() ? "none" : tokenLimits);
        this.tokenLimitInvoker = new TokenLimitInvoker(endpointInvoker(endpointManager), new TokenBudget(tokenLimits, Clock.systemUTC()));
        this.defaultInvoker = tokenLimitInvoker;

        this.beforeHandleProcessors = apiProcessorChainFactory.beforeHandle(api);
        this.afterHandleProcessors = apiProcessorChainFactory.afterHandle(api);
        this.beforeSecurityChainProcessors = apiProcessorChainFactory.beforeSecurityChain(api);
        this.beforeApiExecutionProcessors = apiProcessorChainFactory.beforeApiExecution(api);
        this.afterApiExecutionProcessors = apiProcessorChainFactory.afterApiExecution(api);
        this.onErrorProcessors = apiProcessorChainFactory.onError(api);

        this.organizationFlowChain = flowChainFactory.createOrganizationFlow(api, tracingContext);
        this.apiPlanFlowChain = v4FlowChainFactory.createPlanFlow(api, tracingContext);
        this.apiFlowChain = v4FlowChainFactory.createApiFlow(api, tracingContext);
        this.internalFlowChain = v4FlowChainFactory.createInternalFlow(api, tracingContext);
        this.endpointRequestActionExecutor = new PolicyActionExecutor(PolicyActionType.ENDPOINT_REQUEST, tracingContext.isEnabled());
        this.entrypointResponseActionExecutor = new PolicyActionExecutor(PolicyActionType.ENTRYPOINT_RESPONSE, tracingContext.isEnabled());
        this.terminateActionExecutor = new PolicyActionExecutor(PolicyActionType.TERMINATE, tracingContext.isEnabled());

        this.validateSubscriptionEnabled = configuration.getProperty(API_VALIDATE_SUBSCRIPTION_PROPERTY, Boolean.class, true);
        this.loggingExcludedResponseType = configuration.getProperty(
            REPORTERS_LOGGING_EXCLUDED_RESPONSE_TYPES_PROPERTY,
            String.class,
            null
        );
        this.loggingMaxSize = configuration.getProperty(REPORTERS_LOGGING_MAX_SIZE_PROPERTY, String.class, null);
        this.lifecycleState = Lifecycle.State.INITIALIZED;
    }

    // With a routing table the reactor picks the endpoint group and hands over on failure itself: the API failover
    // would retry on top of it and multiply the provider calls.
    private HttpInvoker endpointInvoker(EndpointManager endpointManager) {
        final HttpEndpointInvoker endpointInvoker = new HttpEndpointInvoker(endpointManager);
        final ModelRoutes routes = ModelRoutes.of(api.getDefinition().getEndpointGroups());
        if (!routes.isEmpty()) {
            if (api.getDefinition().failoverEnabled()) {
                log.warn("API {} routes chat completions by model: its failover configuration is not used", api.getId());
            }
            log.info("LLM API {} routes by model to provider groups: {}", api.getId(), routes);
            return new ModelRoutingInvoker(endpointInvoker, routes);
        }
        if (api.getDefinition().failoverEnabled()) {
            log.info("LLM API {} has no model routing, it uses the API failover", api.getId());
            return new FailoverInvoker(endpointInvoker, api.getDefinition().getFailover(), api.getId(), endpointManager);
        }
        log.info("LLM API {} has no model routing, every request goes to the default endpoint", api.getId());
        return endpointInvoker;
    }

    @Override
    public Api api() {
        return api;
    }

    @Override
    public <R> Optional<R> resource(String name, Class<R> type) {
        return Optional.ofNullable(resourceLifecycleManager.getResource(name, type));
    }

    @Override
    public Completable handle(final MutableExecutionContext ctx) {
        ctx.componentProvider(componentProvider);
        if (ctxTemplateVariableProviders != null) {
            ctx.templateVariableProviders(new HashSet<>(ctxTemplateVariableProviders));
        }

        prepareExecutionContext(ctx);
        // Published only once every attribute its connectors match on (the context path) is in place.
        ctx.setInternalAttribute(ATTR_INTERNAL_ENTRYPOINT_CONNECTOR_RESOLVER, entrypointConnectorResolver);
        prepareMetrics(ctx);

        ctx.withLogger(log).debug("LLM API {} handles {} {}", api.getId(), ctx.request().method(), ctx.request().pathInfo());
        return handleRequest(ctx);
    }

    private void prepareExecutionContext(MutableExecutionContext ctx) {
        prepareCommonAttributes(ctx);
        ctx.setAttribute(ATTR_CONTEXT_PATH, ctx.request().contextPath());
        ctx.setInternalAttribute(InternalContextAttributes.ATTR_INTERNAL_ANALYTICS_CONTEXT, analyticsContext);
        ctx.setInternalAttribute(InternalContextAttributes.ATTR_INTERNAL_TRACING_ENABLED, analyticsContext.isTracingEnabled());
        ctx.setInternalAttribute(InternalContextAttributes.ATTR_INTERNAL_TRACING_VERBOSE_ENABLED, tracingContext.isVerbose());
        ctx.setInternalAttribute(InternalContextAttributes.ATTR_INTERNAL_VALIDATE_SUBSCRIPTION, validateSubscriptionEnabled);
        ctx.logEntries(DEFAULT_EXECUTION_CONTEXT_LOG_ENTRIES);
    }

    private void prepareMetrics(ExecutionContext ctx) {
        final Metrics metrics = ctx.metrics();
        metrics.setApiId(api.getId());
        metrics.setApiName(api.getName());
        metrics.setApiType(api.getDefinition().getType().getLabel());
        metrics.setOrganizationId(api.getOrganizationId());
        metrics.setEnvironmentId(api.getEnvironmentId());
    }

    @Override
    protected void prepareCommonAttributes(MutableExecutionContext ctx) {
        super.prepareCommonAttributes(ctx);
        ctx.setInternalAttribute(ATTR_INTERNAL_INVOKER, defaultInvoker);
    }

    @Override
    protected ExecutionFailure noEntrypointFailure() {
        return new ExecutionFailure(HttpStatusCode.NOT_FOUND_404).message(NO_ENTRYPOINT_FAILURE_MESSAGE);
    }

    private Completable handleRequest(final MutableExecutionContext ctx) {
        return new CompletableReactorChain(startPhaseTracing(ctx, REQUEST))
            .chainWith(executeProcessorChain(ctx, beforeHandleProcessors, REQUEST))
            .chainWith(organizationFlowChain.execute(ctx, REQUEST))
            .chainWith(executeProcessorChain(ctx, beforeSecurityChainProcessors, REQUEST))
            .chainWith(httpSecurityChain.execute(ctx))
            .chainWith(executeProcessorChain(ctx, beforeApiExecutionProcessors, REQUEST))
            .chainWith(handleEntrypointRequest(ctx))
            // Before the publisher's flows, so they see what it did to the request.
            .chainWith(internalFlowChain.execute(ctx, REQUEST))
            .chainWith(apiPlanFlowChain.execute(ctx, REQUEST))
            .chainWith(apiFlowChain.execute(ctx, REQUEST))
            .chainWith(Completable.defer(() -> endpointRequestActionExecutor.executeAll(ctx, ctx.drainOnEndpointRequestActions())))
            .chainWith(upstream -> endRequestPhaseTracing(upstream, ctx))
            .chainWith(invokeBackend(ctx))
            .chainWith(startPhaseTracing(ctx, RESPONSE))
            .chainWith(apiPlanFlowChain.execute(ctx, RESPONSE))
            .chainWith(apiFlowChain.execute(ctx, RESPONSE))
            // After the publisher's flows, so it sees the response they produced.
            .chainWith(internalFlowChain.execute(ctx, RESPONSE))
            .chainWith(executeProcessorChain(ctx, afterApiExecutionProcessors, RESPONSE))
            .chainWithOnError(error -> processThrowable(ctx, error))
            .chainWith(upstream -> timeout(upstream, ctx))
            // Organization post flows always run, whatever timeout or error came before.
            .chainWith(
                new CompletableReactorChain(organizationFlowChain.execute(ctx, RESPONSE)).chainWith(upstream -> timeout(upstream, ctx))
            )
            .chainWithOnError(error -> processOrganizationFlowError(ctx, error))
            // One of these failing or interrupting becomes the response the client is given.
            .chainWith(
                Completable.defer(() ->
                    entrypointResponseActionExecutor.executeAll(ctx, ctx.drainOnEntrypointResponseActions())
                ).onErrorResumeNext(error -> processThrowable(ctx, error))
            )
            .chainWith(handleEntrypointResponse(ctx))
            .chainWithOnError(t -> handleUnexpectedError(ctx, t))
            .chainWith(executeProcessorChain(ctx, afterHandleProcessors, RESPONSE))
            .chainWithOnError(t -> handleUnexpectedError(ctx, t))
            .chainWith(upstream -> recordUsageOnceSent(upstream.andThen(ctx.response().end(ctx)), ctx))
            // After the response: a policy reconciling what it took would otherwise settle before the usage is known.
            .chainWith(new CompletableReactorChain(executeActionsOnTerminate(ctx)).chainWith(upstream -> timeout(upstream, ctx)))
            .doOnSubscribe(disposable -> pendingRequests.incrementAndGet())
            .doOnEvent(throwable -> endPhaseTracing(ctx, RESPONSE, throwable))
            .doOnDispose(() -> {
                endPhaseTracing(ctx, REQUEST, null);
                endPhaseTracing(ctx, RESPONSE, null);
            })
            .doFinally(pendingRequests::decrementAndGet);
    }

    // The usage of a streamed answer is only known once its last chunk has been written, so the line and the tokens
    // counted against the plan limit wait for the end of the response; both happen as well when sending it fails.
    private Completable recordUsageOnceSent(final Completable sendResponse, final MutableExecutionContext ctx) {
        final Completable recordUsage = usageProcessor.execute(ctx).andThen(tokenLimitInvoker.recordUsedTokens(ctx));
        return sendResponse
            .onErrorResumeNext(error -> {
                ctx.withLogger(log).debug("Sending the response failed, recording the usage anyway: {}", error.toString());
                return recordUsage.andThen(Completable.error(error));
            })
            .andThen(Completable.fromRunnable(() -> ctx.withLogger(log).debug("Response sent with status {}", ctx.response().status())))
            .andThen(recordUsage);
    }

    private Completable startPhaseTracing(final MutableExecutionContext ctx, final ExecutionPhase executionPhase) {
        if (!tracingContext.isEnabled()) {
            return Completable.complete();
        }
        return Completable.fromRunnable(() -> {
            final Span executionPhaseSpan = ctx
                .getTracer()
                .startSpanFrom(InternalRequest.builder().name(executionPhase == REQUEST ? "Request phase" : "Response phase").build());
            ctx.putInternalAttribute(phaseSpanAttribute(executionPhase), executionPhaseSpan);
        }).onErrorComplete();
    }

    private CompletableSource endRequestPhaseTracing(final Completable upstream, final MutableExecutionContext ctx) {
        if (!tracingContext.isEnabled()) {
            return upstream;
        }
        return upstream.doOnEvent(throwable -> endPhaseTracing(ctx, REQUEST, throwable));
    }

    private void endPhaseTracing(final MutableExecutionContext ctx, final ExecutionPhase executionPhase, final Throwable throwable) {
        try {
            if (tracingContext.isEnabled()) {
                final String phaseSpanAttribute = phaseSpanAttribute(executionPhase);
                final Span executionPhaseSpan = ctx.getInternalAttribute(phaseSpanAttribute);
                if (executionPhaseSpan != null) {
                    if (throwable == null) {
                        ctx.getTracer().end(executionPhaseSpan);
                    } else {
                        ctx.getTracer().endOnError(executionPhaseSpan, throwable);
                    }
                    ctx.removeInternalAttribute(phaseSpanAttribute);
                }
            }
        } catch (Exception e) {
            ctx.withLogger(log).warn("Unable to end {} tracing phase", executionPhase, e);
        }
    }

    private static String phaseSpanAttribute(final ExecutionPhase executionPhase) {
        return executionPhase == REQUEST ? ATTR_INTERNAL_TRACING_REQUEST_SPAN : ATTR_INTERNAL_TRACING_RESPONSE_SPAN;
    }

    private Completable executeProcessorChain(
        final MutableExecutionContext ctx,
        final ProcessorChain processorChain,
        final ExecutionPhase phase
    ) {
        return HookHelper.hook(() -> processorChain.execute(ctx, phase), processorChain.getId(), processorChainHooks, ctx, phase);
    }

    private Completable invokeBackend(final MutableExecutionContext ctx) {
        return invokeBackend0(ctx)
            .doOnSubscribe(disposable -> initEndpointRequestStart(ctx))
            .doFinally(() -> computeEndpointResponseTtfbMetric(ctx));
    }

    private Completable invokeBackend0(final MutableExecutionContext ctx) {
        return Completable.defer(() -> {
            if (TRUE.equals(ctx.<Boolean>getInternalAttribute(ATTR_INTERNAL_INVOKER_SKIP))) {
                return Completable.complete();
            }
            return getInvoker(ctx)
                .map(invoker -> {
                    ComponentScope.push(ctx, ComponentType.ENDPOINT, invoker.getId());
                    return HookHelper.hook(
                        () -> invoker.invoke(ctx),
                        invoker.getId(),
                        invokerHooks,
                        ctx,
                        endpointExecutionPhase()
                    ).doFinally(() -> ComponentScope.remove(ctx, ComponentType.ENDPOINT, invoker.getId()));
                })
                .orElse(Completable.complete());
        });
    }

    private Optional<HttpInvoker> getInvoker(final MutableExecutionContext ctx) {
        final Object invoker = ctx.getInternalAttribute(ATTR_INTERNAL_INVOKER);
        if (invoker instanceof HttpInvoker reactiveInvoker) {
            return Optional.of(reactiveInvoker);
        } else if (invoker instanceof io.gravitee.gateway.api.Invoker legacyInvoker) {
            return Optional.of(new InvokerAdapter(legacyInvoker));
        }
        return Optional.empty();
    }

    @Override
    protected Completable onTimeout(MutableExecutionContext ctx) {
        return Completable.defer(() -> {
            ComponentScope.push(ctx, ComponentType.SYSTEM, "request-timeout");
            return ctx
                .interruptWith(
                    new ExecutionFailure(HttpStatusCode.GATEWAY_TIMEOUT_504).key(REQUEST_TIMEOUT_KEY).message(REQUEST_TIMEOUT_MESSAGE)
                )
                .onErrorResumeNext(error -> executeProcessorChain(ctx, onErrorProcessors, RESPONSE))
                .doFinally(() -> ComponentScope.remove(ctx, ComponentType.SYSTEM, "request-timeout"));
        });
    }

    private Completable processThrowable(final MutableExecutionContext ctx, final Throwable throwable) {
        if (InterruptionHelper.isInterruption(throwable)) {
            return executeProcessorChain(ctx, afterApiExecutionProcessors, RESPONSE);
        } else if (InterruptionHelper.isInterruptionWithFailure(throwable)) {
            return executeProcessorChain(ctx, onErrorProcessors, RESPONSE);
        }
        ctx.withLogger(log).error("Unexpected error while handling request of LLM API {}", api.getId(), throwable);
        return executeProcessorChain(ctx, onErrorProcessors, RESPONSE);
    }

    private Completable processOrganizationFlowError(final MutableExecutionContext ctx, final Throwable throwable) {
        if (InterruptionHelper.isInterruptionWithFailure(throwable)) {
            return executeProcessorChain(ctx, onErrorProcessors, RESPONSE);
        } else if (InterruptionHelper.isInterruption(throwable)) {
            return Completable.complete();
        }
        return Completable.error(throwable);
    }

    private Completable handleUnexpectedError(final ExecutionContext ctx, final Throwable throwable) {
        return Completable.fromRunnable(() -> {
            // Reports the failure and answers it, so the status the reports name is the one actually sent.
            UnexpectedErrorReporter.recordAndAnswer(
                ctx,
                HttpResponseStatus.INTERNAL_SERVER_ERROR.code(),
                HttpResponseStatus.INTERNAL_SERVER_ERROR.reasonPhrase(),
                throwable,
                log
            );
            computeEndpointResponseTtfbMetric(ctx);
        });
    }

    // Common origin every endpoint duration is derived from. Monotonic: a wall clock cannot measure a duration.
    private static void initEndpointRequestStart(ExecutionContext ctx) {
        ctx.metrics().setEndpointRequestStartNs(System.nanoTime());
    }

    // Time to first byte, also used as the response time for connectors that do not report the end of the body.
    private static void computeEndpointResponseTtfbMetric(ExecutionContext ctx) {
        final Metrics metrics = ctx.metrics();
        final long startNs = metrics.getEndpointRequestStartNs();
        // Already recorded: the backend was invoked once and completed (this is also called from handleUnexpectedError).
        if (startNs > 0 && metrics.getEndpointResponseTtfbNs() < 0) {
            final long ttfbNs = System.nanoTime() - startNs;
            metrics.setEndpointResponseTtfbNs(ttfbNs);
            metrics.setEndpointResponseTimeNs(ttfbNs);
        }
    }

    // Each action gets its turn whatever happened before it; one failing must not replace the answer already given.
    private Completable executeActionsOnTerminate(final MutableExecutionContext ctx) {
        return Completable.defer(() -> {
            final var actions = ctx.drainOnTerminateActions();
            if (actions.isEmpty()) {
                return Completable.complete();
            }
            return Flowable.fromIterable(actions.entrySet()).concatMapCompletable(entry ->
                terminateActionExecutor
                    .execute(ctx, entry.getKey(), entry.getValue())
                    .doOnError(throwable ->
                        ctx.withLogger(log).warn("Action on terminate of policy {} failed", entry.getKey().id(), throwable)
                    )
                    .onErrorComplete()
            );
        });
    }

    @Override
    public List<Acceptor<?>> acceptors() {
        if (acceptors == null) {
            acceptors = new ArrayList<>();
            for (Listener listener : api.getDefinition().getListeners()) {
                if (listener.getType() == ListenerType.HTTP) {
                    acceptors.addAll(httpAcceptors((HttpListener) listener));
                }
            }
        }
        return acceptors;
    }

    private List<HttpAcceptor> httpAcceptors(HttpListener listener) {
        return listener
            .getPaths()
            .stream()
            .map(path -> {
                if (path.getHost() != null) {
                    return httpAcceptorFactory.create(path.getHost(), path.getPath(), this, listener.getServers());
                }
                return (HttpAcceptor) new AccessPointHttpAcceptor(
                    eventManager,
                    httpAcceptorFactory,
                    api.getEnvironmentId(),
                    accessPointManager.getByEnvironmentId(api.getEnvironmentId()),
                    path.getPath(),
                    this,
                    listener.getServers()
                );
            })
            .toList();
    }

    @Override
    public Lifecycle.State lifecycleState() {
        return lifecycleState;
    }

    @Override
    protected void doStart() throws Exception {
        log.debug("LLM API reactor is now starting, preparing API context...");
        final long startTime = System.currentTimeMillis();

        resourceLifecycleManager.start();
        policyManager.start();

        // Needs the started policy manager.
        httpSecurityChain = new HttpSecurityChain(api.getDefinition(), policyManager, REQUEST);
        if (tracingContext.isEnabled()) {
            httpSecurityChain.addHooks(List.of(new TracingHook("Security")));
        }

        tracingContext.start();
        analyticsContext = createAnalyticsContext();
        if (analyticsContext.isEnabled()) {
            if (analyticsContext.isLoggingEnabled()) {
                invokerHooks.add(new LoggingHook());
            }
            if (analyticsContext.isTracingEnabled()) {
                invokerHooks.add(new InvokerTracingHook("Invoker"));
            }
        }

        endpointManager.start();

        services = apiServicePluginManager
            .getAllFactories()
            .stream()
            .<ApiService>map(apiServiceFactory -> apiServiceFactory.createService(deploymentContext))
            .filter(Objects::nonNull)
            .toList();
        Completable.concat(services.stream().map(ApiService::start).toList()).blockingAwait();

        lifecycleState = Lifecycle.State.STARTED;
        log.debug("LLM API reactor started in {} ms", System.currentTimeMillis() - startTime);
        dumpAcceptors();
    }

    private AnalyticsContext createAnalyticsContext() {
        final LoggingContext loggingContext = Optional.ofNullable(api.getDefinition().getAnalytics())
            .map(analytics -> {
                final LoggingContext context = new LoggingContext(analytics.getLogging());
                context.setOtelLogsEnabled(AnalyticsUtils.isOtelLogsEnabled(analytics));
                context.setMaxSizeLogMessage(loggingMaxSize);
                context.setExcludedResponseTypes(loggingExcludedResponseType);
                context.setLogGuardService(logGuardService);
                return context;
            })
            .orElse(null);
        return new AnalyticsContext(api.getDefinition().getAnalytics(), loggingContext, tracingContext);
    }

    @Override
    protected void doStop() throws Exception {
        this.lifecycleState = Lifecycle.State.STOPPING;
        try {
            Completable.concat(services.stream().map(ApiService::stop).toList()).blockingAwait();

            entrypointConnectorResolver.preStop();
            endpointManager.preStop();

            if (!node.lifecycleState().equals(Lifecycle.State.STARTED)) {
                log.debug("Current node is not started, LLM API reactor will be stopped immediately");
                // No grace period here: the count is read before the teardown empties it.
                warnAboutRequestsCutShort(pendingRequests.get());
                stopNow();
            } else {
                log.debug("Current node is started, LLM API reactor will wait for pending requests before stopping");
                stopUntil().onErrorComplete().subscribe();
            }
        } catch (Exception e) {
            log.warn("An error occurred when trying to stop the LLM API reactor {}", this, e);
        }
    }

    @Override
    protected void stopNow() throws Exception {
        log.debug("LLM API reactor is now stopping, closing context for {} ...", this);

        entrypointConnectorResolver.stop();
        endpointManager.stop();
        policyManager.stop();
        resourceLifecycleManager.stop();
        tracingContext.stop();

        lifecycleState = Lifecycle.State.STOPPED;
        log.debug("LLM API reactor is now stopped: {}", this);
    }

    @Override
    public String toString() {
        return "LlmApiReactor API id[" + api.getId() + "] name[" + api.getName() + "] version[" + api.getApiVersion() + ']';
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        return api.equals(((LlmApiReactor) o).api);
    }

    @Override
    public int hashCode() {
        return Objects.hash(api);
    }
}
