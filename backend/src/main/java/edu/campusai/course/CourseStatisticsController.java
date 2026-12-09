package edu.campusai.course;

import edu.campusai.auth.Accounts;
import edu.campusai.web.ApiResult;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/campusai/courses/{course}")
public class CourseStatisticsController {
    private final Accounts accounts;
    private final CourseStatistics statistics;

    public CourseStatisticsController(Accounts accounts, CourseStatistics statistics) {
        this.accounts = accounts;
        this.statistics = statistics;
    }

    @PutMapping("/visits/{eventId}")
    public ApiResult enter(Authentication auth, @PathVariable long course, @PathVariable String eventId) {
        return ApiResult.success().with("data", statistics.enter(accounts.authenticated(auth), course, eventId));
    }

    @GetMapping("/statistics")
    public ApiResult statistics(Authentication auth, @PathVariable long course, @RequestParam String from,
                                @RequestParam String until) {
        return ApiResult.success().with("data", statistics.query(accounts.authenticated(auth), course, from, until));
    }
}
