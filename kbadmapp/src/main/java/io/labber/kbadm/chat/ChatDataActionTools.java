//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.stereotype.Component;

import io.labber.kbadm.WireJson;
import io.labber.kbadm.config.DataActionConfig;
import io.labber.kbadm.data.DataActionContext;
import io.labber.kbadm.data.DataActionPlan;
import io.labber.kbadm.data.DataActionReadRequest;
import io.labber.kbadm.data.DataActionReadResult;
import io.labber.kbadm.data.DataActionRegistry;
import io.labber.kbadm.data.DataActionResult;
import io.labber.kbadm.data.DataActionService;
import io.labber.kbadm.data.DataActionWriteRequest;

/**
 * Decorates one authenticated chat request with the registered data
 * actions. No action is registered here: the actions are discovered
 * from the server configuration ({@code config.json}) through the
 * {@link DataActionRegistry}, which also supplies each action's tool
 * name, description, and input schema. This class only decides which
 * discovered actions the request is granted, binds them to the
 * request's immutable context, and dispatches invocations to the
 * configuration-driven {@link DataActionService}.
 *
 * <p>The service is stateless; every callback captures a new immutable
 * context and event consumer, so no principal or conversation can leak
 * between calls. There is deliberately no automatic write tool: a
 * write action's plan step is confirmed only by a later request with
 * {@code confirmPlanId}.</p>
 */
@Component
public class ChatDataActionTools {

	private final DataActionRegistry dataActionRegistry;
	private final DataActionService dataActionService;
	private final ChatAccessService chatAccessService;

	public ChatDataActionTools(
		DataActionRegistry dataActionRegistry,
		DataActionService dataActionService,
		ChatAccessService chatAccessService
	) {
		this.dataActionRegistry = dataActionRegistry;
		this.dataActionService = dataActionService;
		this.chatAccessService = chatAccessService;
	}

	/**
	 * Return only the granted operations of the discovered actions. In
	 * particular a write action contributes its plan tool, never an
	 * apply tool: the write itself is performed by the separate
	 * {@code confirmPlanId} request.
	 *
	 * @param context the immutable principal context
	 * @param conversationId the conversation that owns any resulting plan
	 * @param events request-local SSE outcome sink
	 * @return the allowed read/plan callbacks
	 */
	public List<ToolCallback> callbacks(
		ChatContext context,
		String conversationId,
		Consumer<ChatActionEvent> events
	) {
		List<ToolCallback> callbacks = new ArrayList<ToolCallback>();
		for( DataActionConfig action : this.dataActionRegistry.discover() ) {
			if( DataActionRegistry.OPERATION_READ.equals(
				action.getOperation()
			) ) {
				if( context.canReadAction(action.getId()) ) {
					callbacks.add(
						readCallback(action, context, conversationId, events)
					);
				}
			} else if( DataActionRegistry.OPERATION_WRITE.equals(
				action.getOperation()
			) ) {
				if( context.canWriteAction(action.getId()) ) {
					callbacks.add(
						planCallback(action, context, conversationId, events)
					);
				}
			}
		}
		return callbacks;
	}

	private ToolCallback readCallback(
		DataActionConfig action,
		ChatContext context,
		String conversationId,
		Consumer<ChatActionEvent> events
	) {
		DataActionContext actionContext =
			this.chatAccessService.dataActionContext(
				context, conversationId, action.getId(), false
			);
		return FunctionToolCallback
			.<DataActionReadRequest, DataActionReadResult>builder(
				this.dataActionRegistry.toolName(action),
				(input, toolContext) -> this.read(
					input, action, actionContext, events
				)
			)
			.description(action.getDescription())
			.inputSchema(this.dataActionRegistry.readInputSchema())
			.inputType(DataActionReadRequest.class)
			.build();
	}

	private ToolCallback planCallback(
		DataActionConfig action,
		ChatContext context,
		String conversationId,
		Consumer<ChatActionEvent> events
	) {
		DataActionContext actionContext =
			this.chatAccessService.dataActionContext(
				context, conversationId, action.getId(), true
			);
		return FunctionToolCallback
			.<DataActionWriteRequest, DataActionPlan>builder(
				this.dataActionRegistry.toolName(action),
				(input, toolContext) -> this.plan(
					input, action, actionContext, events
				)
			)
			.description(action.getDescription())
			.inputSchema(
				this.dataActionRegistry.writeInputSchema(action)
			)
			.inputType(DataActionWriteRequest.class)
			.build();
	}

	private DataActionReadResult read(
		DataActionReadRequest input,
		DataActionConfig action,
		DataActionContext context,
		Consumer<ChatActionEvent> events
	) {
		try {
			DataActionReadResult result = this.dataActionService.read(
				input, action.getId(), context
			);
			events.accept(new ChatActionEvent(
				"data-read", WireJson.toJson(result)
			));
			return result;
		} catch( RuntimeException e ) {
			events.accept(error("data-read", e));
			throw e;
		}
	}

	private DataActionPlan plan(
		DataActionWriteRequest input,
		DataActionConfig action,
		DataActionContext context,
		Consumer<ChatActionEvent> events
	) {
		try {
			DataActionPlan result = this.dataActionService.plan(
				input, action.getId(), context
			);
			events.accept(new ChatActionEvent(
				"data-plan", WireJson.toJson(result)
			));
			return result;
		} catch( RuntimeException e ) {
			events.accept(error("data-plan", e));
			throw e;
		}
	}

	/**
	 * Apply only the explicitly confirmed, owner-bound plan. The plan
	 * carries its own action id, so no action is selected here: the
	 * confirmation resolves the action the plan was created for, and
	 * the executor re-checks that the principal still holds its grant.
	 */
	public DataActionResult confirm(
		ChatContext context,
		String conversationId,
		String planId
	) {
		DataActionContext actionContext =
			this.chatAccessService.confirmContext(context, conversationId);
		return this.dataActionService.apply(planId, actionContext);
	}

	private static ChatActionEvent error(
		String event,
		RuntimeException exception
	) {
		return new ChatActionEvent(
			event + "-error",
			WireJson.toJson(java.util.Map.of(
				"error", exception.getClass().getSimpleName()
			))
		);
	}

}