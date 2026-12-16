package com.portfolio.dtos.Ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class AiChatMessage {
    /** "user" or "assistant". */
    @NotBlank
    private String role;
    @NotBlank
    @Size(max = 4000)
    private String content;
}
