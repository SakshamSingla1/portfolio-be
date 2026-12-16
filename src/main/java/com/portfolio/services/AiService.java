package com.portfolio.services;

import com.portfolio.dtos.Ai.*;
import com.portfolio.exceptions.GenericException;

/**
 * AI assistant for the admin portal (Google Gemini). Every method is read-only with respect to
 * the user's portfolio: it reads their data to ground its answers and returns text or
 * proposals, but never saves anything. Applying a proposal is a separate, explicit user action
 * that goes through the normal CRUD endpoints.
 */
public interface AiService {
    AiStatusResponse status() throws GenericException;

    AiDraftResponse draft(AiDraftRequest request) throws GenericException;

    AiChatResponse chat(AiChatRequest request) throws GenericException;

    AiInsightsResponse insights(boolean refresh) throws GenericException;

    AiCommandResponse command(AiCommandRequest request) throws GenericException;
}
