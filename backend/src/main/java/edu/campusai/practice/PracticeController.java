package edu.campusai.practice;

import edu.campusai.auth.Accounts;
import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.web.ApiResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/campusai")
public class PracticeController {
    private final Accounts accounts;
    private final CoursePractice practice;

    public PracticeController(Accounts accounts, CoursePractice practice) {
        this.accounts = accounts;
        this.practice = practice;
    }

    private Account actor(Authentication auth) {
        return accounts.find(auth.getName());
    }

    private ApiResult data(Object value) {
        return ApiResult.success().with("data", value);
    }

    @GetMapping("/courses/{course}/questions")
    public ApiResult bank(Authentication auth, @PathVariable long course) {
        return data(practice.bank(actor(auth), course));
    }

    @PostMapping("/courses/{course}/questions")
    public ApiResult create(Authentication auth, @PathVariable long course, @RequestBody CoursePractice.Form form) {
        return data(practice.save(actor(auth), course, null, form));
    }

    @PutMapping("/courses/{course}/questions/{id}")
    public ApiResult edit(Authentication auth, @PathVariable long course, @PathVariable String id,
                          @RequestBody CoursePractice.Form form) {
        return data(practice.save(actor(auth), course, id, form));
    }

    @DeleteMapping("/courses/{course}/questions/{id}")
    public ApiResult remove(Authentication auth, @PathVariable long course, @PathVariable String id) {
        practice.remove(actor(auth), course, id);
        return ApiResult.success();
    }

    @GetMapping("/courses/{course}/practice")
    public ResponseEntity<ApiResult> start(Authentication auth, @PathVariable long course,
                                           @RequestParam(required = false) Long chapterId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(data(practice.start(actor(auth), course, chapterId)));
    }

    @PostMapping("/courses/{course}/practice-attempts")
    public ApiResult submit(Authentication auth, @PathVariable long course, @RequestBody CoursePractice.Submission form) {
        return data(practice.submit(actor(auth), course, form));
    }

    @GetMapping("/courses/{course}/practice-attempts")
    public ApiResult results(Authentication auth, @PathVariable long course) {
        return data(practice.courseResults(actor(auth), course));
    }

    @GetMapping("/practice-attempts")
    public ApiResult history(Authentication auth, @RequestParam(required = false) Long courseId) {
        return data(practice.history(actor(auth), courseId));
    }

    @GetMapping("/wrong-questions")
    public ApiResult wrong(Authentication auth, @RequestParam(required = false) Long courseId) {
        return data(practice.wrong(actor(auth), courseId));
    }
}
