package com.videosearch.controller;

import com.videosearch.dto.AdminUserResponse;
import com.videosearch.repository.UserRepository;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** For the ADMIN role only: SecurityConfig refuses /api/admin/** to everyone else (403). */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final UserRepository users;

    public AdminController(UserRepository users) {
        this.users = users;
    }

    /** Every account with its number of videos; never password hashes. */
    @GetMapping("/users")
    public List<AdminUserResponse> users() {
        return users.findAllWithVideoCounts();
    }
}
