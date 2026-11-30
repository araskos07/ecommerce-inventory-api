package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.assistant.provider.ChatMessage;
import com.araskos.ecommerce.assistant.provider.ToolCall;
import com.araskos.ecommerce.assistant.provider.ToolSpec;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.user.Permission;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The read-only tools and the rules for running them. Permissions are checked against the {@link Caller}
 * captured when the question arrived, never against whatever happens to be on the current thread: a tool
 * runs only when that caller's role grants the assistant and the tool's permission (checked again on every
 * call, not just when the list is offered) and only while the thread carries that same caller's security
 * context, so the controllers it reads through apply their own checks to the same person. Anything else is
 * refused. Tool output is size-capped and wrapped as untrusted data.
 */
@Component
public class ToolRegistry {

    private static final Logger log = LoggerFactory.getLogger(ToolRegistry.class);

    public static final String UNTRUSTED = "untrusted_data";

    private final Map<String, AssistantTool> tools;
    private final JsonMapper json;

    public ToolRegistry(List<AssistantTool> tools, JsonMapper json) {
        // Sorted by name, so the tool list is identical on every request and stays in the prompt cache
        this.tools = tools.stream().sorted(Comparator.comparing(AssistantTool::name))
                .collect(Collectors.toMap(AssistantTool::name, Function.identity(), (a, b) -> a, java.util.LinkedHashMap::new));
        this.json = json;
    }

    /** The tools the caller may use, as offered to the model. */
    public List<ToolSpec> specsFor(Caller caller) {
        if (caller == null || !caller.can(Permission.ASSISTANT_USE)) {
            return List.of();
        }
        return tools.values().stream().filter(t -> allowed(t, caller))
                .map(t -> new ToolSpec(t.name(), t.description(), json.readTree(t.schema())))
                .toList();
    }

    public List<String> names() {
        return List.copyOf(tools.keySet());
    }

    private static boolean allowed(AssistantTool tool, Caller caller) {
        return tool.permission() == null || caller.can(tool.permission());
    }

    /** What happened to one tool call. */
    public record Outcome(ChatMessage.ToolResult result, boolean allowed, boolean ran) {
    }

    /** Runs one tool call for the caller and returns what goes back to the model. */
    public Outcome execute(ToolCall call, Caller caller, int maxChars) {
        AssistantTool tool = tools.get(call.name());
        if (tool == null) {
            return error(call, "There is no tool named " + Clip.text(call.name(), 60), true);
        }
        if (caller == null || !caller.can(Permission.ASSISTANT_USE) || !allowed(tool, caller)) {
            return error(call, "The signed-in person's role does not include this information."
                    + " Do not try to get it another way.", false);
        }
        // Fail closed when the thread does not carry this caller's own security context
        if (!caller.matches(SecurityContextHolder.getContext().getAuthentication())) {
            log.warn("Assistant tool {} refused: the caller's security context is missing on this thread", tool.name());
            return error(call, "The lookup is not available right now.", false);
        }
        if (call.arguments() == null) {
            return error(call, "The arguments were not a valid JSON object: " + Clip.text(call.rawArguments(), 200), true);
        }
        Object value;
        try {
            value = tool.run(new ToolArgs(call.arguments()), caller);
        } catch (ToolArgumentException e) {
            return error(call, "Invalid arguments: " + e.getMessage(), true);
        } catch (AccessDeniedException e) {
            return error(call, "The signed-in person's role does not include this information.", false);
        } catch (ResourceNotFoundException e) {
            return error(call, "Nothing was found for these arguments.", true);
        } catch (BusinessException | IllegalArgumentException e) {
            return error(call, "The lookup was refused: " + Clip.text(e.getMessage(), 200), true);
        } catch (RuntimeException e) {
            log.warn("Assistant tool {} failed", tool.name(), e);
            return error(call, "The lookup failed. Tell the person it did not work.", true);
        }
        ObjectNode wrapped = json.createObjectNode();
        wrapped.set(UNTRUSTED, json.valueToTree(value));
        String text = json.writeValueAsString(wrapped);
        if (text.length() > maxChars) {
            text = cut(text, maxChars);
        }
        return new Outcome(new ChatMessage.ToolResult(call.id(), call.name(), text, false), true, true);
    }

    /**
     * An excerpt of an oversized result, sized so that the final serialised text stays within the cap:
     * quotes and backslashes in the excerpt are escaped again, which can make it up to twice as long.
     */
    private String cut(String text, int maxChars) {
        int keep = Math.max(0, Math.min(text.length(), maxChars - 300));
        while (true) {
            ObjectNode cut = json.createObjectNode();
            cut.put(UNTRUSTED + "_excerpt", text.substring(0, keep));
            cut.put("truncated", true);
            cut.put("notice", "The result was too long and was cut. Ask again with narrower filters or fewer rows.");
            String out = json.writeValueAsString(cut);
            if (out.length() <= maxChars || keep == 0) {
                return out;
            }
            keep = Math.max(0, keep - Math.max(1, out.length() - maxChars));
        }
    }

    private Outcome error(ToolCall call, String message, boolean allowed) {
        ObjectNode node = json.createObjectNode();
        node.put("error", message);
        return new Outcome(new ChatMessage.ToolResult(call.id(), call.name(), json.writeValueAsString(node), true),
                allowed, false);
    }
}
