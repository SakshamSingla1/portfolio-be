package com.portfolio.dtos.Ai;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class AiChatRequest {
    /** Conversation so far, oldest first; the last entry is the new user message. */
    @NotEmpty
    @Size(max = 30)
    @Valid
    private List<AiChatMessage> messages;
    /** Admin route the user is looking at, so "this page" can be understood. */
    private String currentRoute;
}
