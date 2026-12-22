package com.videosearch.controller;

import com.videosearch.dto.JobResponse;
import com.videosearch.service.JobService;
import com.videosearch.service.TestUserProvider;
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
    private final TestUserProvider currentUser;

    public JobController(JobService jobs, TestUserProvider currentUser) {
        this.jobs = jobs;
        this.currentUser = currentUser;
    }

    @GetMapping("/{id}")
    public JobResponse get(@PathVariable long id) {
        return jobs.get(currentUser.currentUserId(), id);
    }

    @PostMapping("/{id}/retry")
    public JobResponse retry(@PathVariable long id) {
        return jobs.retry(currentUser.currentUserId(), id);
    }
}
