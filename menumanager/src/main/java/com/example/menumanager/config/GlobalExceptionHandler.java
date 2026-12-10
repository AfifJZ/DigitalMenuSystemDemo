package com.example.menumanager.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ui.Model;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Catches any unhandled exception in the web layer and returns a friendly
 * error page instead of the bare Whitelabel page. The full exception and
 * stack trace are still logged so the cause is visible in the logs.
 */
@ControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(Exception.class)
    public Object handleAnyException(Exception ex, Model model, HttpServletResponse response) {
        // Spring's own web errors (404 not found, 405 wrong method, 400 bad
        // request...) keep their real HTTP status; everything else is a 500.
        int status = ex instanceof ErrorResponse errorResponse
                ? errorResponse.getStatusCode().value()
                : 500;
        if (status >= 500) {
            log.error("Unhandled exception while rendering a page", ex);
        } else {
            log.debug("Request failed with status {}: {}", status, ex.getMessage());
        }
        response.setStatus(status);

        // The page shown to the visitor never includes the exception class
        // or message: those can leak internals (SQL, file paths). The log
        // line above has everything needed to debug.
        model.addAttribute("status", status);
        model.addAttribute("error", status >= 500 ? "Internal Server Error" : "Request error");
        return "error";
    }
}
