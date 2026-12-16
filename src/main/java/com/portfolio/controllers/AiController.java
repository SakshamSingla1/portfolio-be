package com.portfolio.controllers;

import com.portfolio.dtos.Ai.*;
import com.portfolio.exceptions.GenericException;
import com.portfolio.payload.ApiResponse;
import com.portfolio.payload.ResponseModel;
import com.portfolio.services.AiService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("api/v1/ai")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class AiController {

    private final AiService aiService;

    @Operation(summary = "AI availability", description = "Whether AI features are configured, the model in use, and the caller's remaining calls today.")
    @GetMapping("/status")
    public ResponseEntity<ResponseModel<AiStatusResponse>> status() throws GenericException {
        return ApiResponse.respond(aiService.status(), "AI status", "Failed to read AI status");
    }

    @Operation(summary = "Write with AI", description = "Drafts or rewrites one form field (bio, experience, project, blog post...) grounded in the caller's portfolio.")
    @PostMapping("/draft")
    public ResponseEntity<ResponseModel<AiDraftResponse>> draft(@Valid @RequestBody AiDraftRequest request) throws GenericException {
        return ApiResponse.respond(aiService.draft(request), "Draft generated", "Failed to generate draft");
    }

    @Operation(summary = "Copilot chat", description = "Answers a question about the caller's portfolio and proposes edits. Proposals are never applied by this endpoint.")
    @PostMapping("/chat")
    public ResponseEntity<ResponseModel<AiChatResponse>> chat(@Valid @RequestBody AiChatRequest request) throws GenericException {
        return ApiResponse.respond(aiService.chat(request), "Copilot replied", "Copilot failed to reply");
    }

    @Operation(summary = "Dashboard insights", description = "Plain-language summary of the caller's analytics plus ranked improvement suggestions. Cached for an hour unless refresh=true.")
    @GetMapping("/insights")
    public ResponseEntity<ResponseModel<AiInsightsResponse>> insights(@RequestParam(defaultValue = "false") boolean refresh) throws GenericException {
        return ApiResponse.respond(aiService.insights(refresh), "Insights generated", "Failed to generate insights");
    }

    @Operation(summary = "Command bar", description = "Turns a natural-language request into an admin page to open, or hands it to the copilot.")
    @PostMapping("/command")
    public ResponseEntity<ResponseModel<AiCommandResponse>> command(@Valid @RequestBody AiCommandRequest request) throws GenericException {
        return ApiResponse.respond(aiService.command(request), "Command resolved", "Failed to resolve command");
    }
}
