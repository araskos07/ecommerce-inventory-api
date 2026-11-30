package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.user.Permission;

/**
 * A read-only tool the assistant may call. Tools wrap the same controller methods the pages use, so the
 * controller's own permission check runs too; nothing here can create, change or delete data.
 */
public interface AssistantTool {

    /** Name the model calls the tool by (lower case, underscores). */
    String name();

    /** What the tool returns and when to use it; the model reads this to decide. */
    String description();

    /** JSON schema of the arguments (an object with additionalProperties false). */
    String schema();

    /** The permission the signed-in person needs, or null when every assistant user may call it. */
    Permission permission();

    /**
     * Runs the tool for the caller (whose permission was already checked). Returns plain records, lists and
     * maps (sent as JSON).
     */
    Object run(ToolArgs args, Caller caller);
}
