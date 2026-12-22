package com.videosearch.controller;

import com.videosearch.dto.JobResponse;
import com.videosearch.security.CurrentUser;
import com.videosearch.service.JobService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Job status and retry (DESIGN.md 10.6). The library page asks for the status every 2 s. */
@RestController
@RequestMapping("/api/jobs")
public class JobController {

    private final JobService jobs;

    public JobController(JobService jobs) {
        this.jobs = jobs;
    }

    @GetMapping("/{id}")
    public JobResponse get(@AuthenticationPrincipal CurrentUser user, @PathVariable long id) {
        return jobs.get(user, id);
    }

    @PostMapping("/{id}/retry")
    public JobResponse retry(@AuthenticationPrincipal CurrentUser user, @PathVariable long id) {
        return jobs.retry(user, id);
    }
}
