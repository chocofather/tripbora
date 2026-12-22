package com.tripbora.service.bookmark;

import com.tripbora.model.BookmarkTargetType;
import com.tripbora.repository.bookmark.BookmarkMapper;
import com.tripbora.service.course.CourseService;
import com.tripbora.service.post.PostService;
import com.tripbora.service.travelinfo.TravelInfoService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ContentBookmarkService {

    private final BookmarkMapper bookmarkMapper;
    private final PostService postService;
    private final CourseService courseService;
    private final TravelInfoService travelInfoService;

    @Transactional
    public void bookmarkPost(Long postId, Long userId) {
        postService.requireBookmarkablePostForUpdate(postId);
        bookmarkMapper.insertIgnore(userId, BookmarkTargetType.POST.name(), postId);
    }

    @Transactional
    public void unbookmarkPost(Long postId, Long userId) {
        postService.requireBookmarkablePostForUpdate(postId);
        bookmarkMapper.delete(userId, BookmarkTargetType.POST.name(), postId);
    }

    @Transactional
    public void bookmarkCourse(Long courseId, Long userId) {
        courseService.requireBookmarkableCourseForUpdate(courseId);
        bookmarkMapper.insertIgnore(userId, BookmarkTargetType.COURSE.name(), courseId);
    }

    @Transactional
    public void unbookmarkCourse(Long courseId, Long userId) {
        courseService.requireBookmarkableCourseForUpdate(courseId);
        bookmarkMapper.delete(userId, BookmarkTargetType.COURSE.name(), courseId);
    }

    @Transactional
    public void bookmarkTravelInfo(Long infoId, Long userId) {
        travelInfoService.requireBookmarkableTravelInfoForUpdate(infoId);
        bookmarkMapper.insertIgnore(userId, BookmarkTargetType.TRAVEL_INFO.name(), infoId);
    }

    @Transactional
    public void unbookmarkTravelInfo(Long infoId, Long userId) {
        travelInfoService.requireBookmarkableTravelInfoForUpdate(infoId);
        bookmarkMapper.delete(userId, BookmarkTargetType.TRAVEL_INFO.name(), infoId);
    }
}
