package org.example.core.boundary.port;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.example.core.domain.tool.ToolSchema;

public interface ToolPort {

    List<ToolSchema> listTools();

    ToolOutcome call(String tool, Map<String, Object> args, Duration timeout);
}
