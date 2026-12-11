-- 本机演示库的可选样例。教师生成新加入码后，重启保留教师生成的值。
INSERT INTO campus_course_invitation (course_id, join_code)
SELECT 2, 'SE101LOCAL' WHERE EXISTS (
    SELECT 1 FROM campus_course WHERE id = 2
) AND NOT EXISTS (
    SELECT 1 FROM campus_course_invitation WHERE course_id = 2
);
