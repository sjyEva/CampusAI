package edu.campusai.course;

import edu.campusai.auth.Accounts;
import edu.campusai.auth.DemoAccounts.Account;
import edu.campusai.course.CourseManagement.ChapterForm;
import edu.campusai.course.CourseManagement.CourseForm;
import edu.campusai.course.CourseManagement.Invitation;
import edu.campusai.web.ApiResult;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/campusai")
public class CourseManagementController {
    private final Accounts accounts;
    private final CourseManagement courses;
    private final MaterialFavorites favorites;

    public CourseManagementController(Accounts accounts, CourseManagement courses, MaterialFavorites favorites) {
        this.accounts = accounts;
        this.courses = courses;
        this.favorites = favorites;
    }

    @PostMapping("/courses")
    public ApiResult create(Authentication principal, @RequestBody CourseForm form) {
        return data(courses.create(actor(principal), form));
    }

    @GetMapping("/courses/{id}/management")
    public ApiResult management(Authentication principal, @PathVariable long id) {
        return data(courses.managed(actor(principal), id));
    }

    @PatchMapping("/courses/{id}")
    public ApiResult edit(Authentication principal, @PathVariable long id, @RequestBody CourseForm form) {
        return data(courses.edit(actor(principal), id, form));
    }

    @DeleteMapping("/courses/{id}")
    public ApiResult delete(Authentication principal, @PathVariable long id) {
        courses.delete(actor(principal), id);
        return ApiResult.success();
    }

    @PostMapping("/courses/{id}/join-code")
    public ApiResult rotate(Authentication principal, @PathVariable long id) {
        return data(courses.rotate(actor(principal), id));
    }

    @PostMapping("/courses/join")
    public ApiResult join(Authentication principal, @RequestBody Invitation code) {
        return data(courses.join(actor(principal), code));
    }

    @PostMapping("/courses/{id}/chapters")
    public ApiResult createChapter(Authentication principal, @PathVariable long id, @RequestBody ChapterForm form) {
        return data(courses.chapter(actor(principal), id, null, form));
    }

    @PatchMapping("/courses/{id}/chapters/{chapterId}")
    public ApiResult editChapter(Authentication principal, @PathVariable long id, @PathVariable long chapterId,
                                 @RequestBody ChapterForm form) {
        return data(courses.chapter(actor(principal), id, chapterId, form));
    }

    @DeleteMapping("/courses/{id}/chapters/{chapterId}")
    public ApiResult deleteChapter(Authentication principal, @PathVariable long id, @PathVariable long chapterId) {
        courses.deleteChapter(actor(principal), id, chapterId);
        return ApiResult.success();
    }

    @GetMapping("/favorites")
    public ApiResult favorites(Authentication principal) {
        return data(favorites.list(actor(principal)));
    }

    @PutMapping("/courses/{id}/materials/{materialId}/favorite")
    public ApiResult collect(Authentication principal, @PathVariable long id, @PathVariable String materialId) {
        favorites.change(actor(principal), id, materialId, true);
        return ApiResult.success();
    }

    @DeleteMapping("/courses/{id}/materials/{materialId}/favorite")
    public ApiResult remove(Authentication principal, @PathVariable long id, @PathVariable String materialId) {
        favorites.change(actor(principal), id, materialId, false);
        return ApiResult.success();
    }

    private Account actor(Authentication principal) { return accounts.authenticated(principal); }
    private static ApiResult data(Object value) { return ApiResult.success().with("data", value); }
}
