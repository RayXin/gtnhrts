package com.gtnhrts.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AssistantResponseTest {
    @Test void joinsTextPartsAndNeverExecutesTruncatedArguments() {
        var answer = AiToolSchema.parseAssistantResponse("""
            {"choices":[{"message":{"content":[{"type":"text","text":"first "},
              {"type":"reasoning","text":"hidden"},{"type":"text","text":"second"}]},"finish_reason":"stop"}]}
            """);
        assertEquals("first second", answer.content);
        assertFalse(answer.truncated);
        var shortReply = AiToolSchema.parseAssistantResponse("""
            {"choices":[{"message":{"content":"partial","tool_calls":[{"id":"1","function":{
              "name":"start_craft","arguments":"{"}}]},"finish_reason":"length"}]}
            """);
        assertTrue(shortReply.truncated);
        assertEquals("partial", shortReply.content);
        assertFalse(shortReply.hasToolCalls());
    }
}
