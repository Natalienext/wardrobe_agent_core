package org.example.core.boundary.port;

import java.util.List;

import org.example.core.domain.tool.ToolSchema;
import org.example.core.domain.window.Window;

public record ModelRequest(Window window, List<ToolSchema> tools) {

    public ModelRequest {
        tools = List.copyOf(tools);
    }
}
