-- Narrow override for the two-course rehearsal fixture.
UPDATE campus_course SET teacher_username = 'teacher2'
WHERE id = 2 AND course_code = 'SE101' AND teacher_username = 'teacher';
