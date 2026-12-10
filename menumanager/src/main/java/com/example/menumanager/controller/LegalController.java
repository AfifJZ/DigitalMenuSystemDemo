package com.example.menumanager.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Public legal pages: terms, privacy, refunds and cookies.
 *
 * <p>The operator details come from configuration (see the app.legal.*
 * keys in application.properties) so every deployment shows its own
 * real business name and contact details instead of placeholder text.
 */
@Controller
public class LegalController {

    @Value("${app.legal.operator-name:}")
    private String operatorName;

    @Value("${app.legal.registration-number:}")
    private String registrationNumber;

    @Value("${app.legal.address:}")
    private String address;

    @Value("${app.legal.contact-email:}")
    private String contactEmail;

    @Value("${app.legal.contact-phone:}")
    private String contactPhone;

    @Value("${app.legal.last-updated:11 December 2026}")
    private String lastUpdated;

    @ModelAttribute
    public void legalDetails(Model model) {
        model.addAttribute("operatorName", blankToNull(operatorName));
        model.addAttribute("registrationNumber", blankToNull(registrationNumber));
        model.addAttribute("operatorAddress", blankToNull(address));
        model.addAttribute("contactEmail", blankToNull(contactEmail));
        model.addAttribute("contactPhone", blankToNull(contactPhone));
        model.addAttribute("lastUpdated", lastUpdated);
    }

    @GetMapping("/terms")
    public String terms(Model model) {
        model.addAttribute("page", "terms");
        return "legal/terms";
    }

    @GetMapping("/privacy")
    public String privacy(Model model) {
        model.addAttribute("page", "privacy");
        return "legal/privacy";
    }

    @GetMapping("/refunds")
    public String refunds(Model model) {
        model.addAttribute("page", "refunds");
        return "legal/refunds";
    }

    @GetMapping("/cookies")
    public String cookies(Model model) {
        model.addAttribute("page", "cookies");
        return "legal/cookies";
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
