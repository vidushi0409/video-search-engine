package com.videosearch.controller;

import com.videosearch.security.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * The web pages (DESIGN.md 10.7). Each page is a Thymeleaf template; its script then talks to
 * the REST API, so the pages use exactly the same checks as every other client.
 */
@Controller
public class PageController {

    /** Already logged in? Then straight to the library. */
    @GetMapping("/login")
    public String login(@AuthenticationPrincipal CurrentUser user) {
        return user == null ? "login" : "redirect:/";
    }

    @GetMapping("/register")
    public String register(@AuthenticationPrincipal CurrentUser user) {
        return user == null ? "register" : "redirect:/";
    }

    @GetMapping("/")
    public String library(@AuthenticationPrincipal CurrentUser user, Model model) {
        model.addAttribute("user", user);
        return "library";
    }

    @GetMapping("/search")
    public String search(@AuthenticationPrincipal CurrentUser user, Model model) {
        model.addAttribute("user", user);
        return "search";
    }

    /** The player; ?t=15&end=30 jumps to the clip from 15 to 30 s. */
    @GetMapping("/videos/{id}")
    public String player(@AuthenticationPrincipal CurrentUser user, @PathVariable long id, Model model) {
        model.addAttribute("user", user);
        model.addAttribute("videoId", id);
        return "player";
    }
}
