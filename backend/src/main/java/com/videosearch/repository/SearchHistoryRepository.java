package com.videosearch.repository;

import com.videosearch.entity.SearchHistory;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SearchHistoryRepository extends JpaRepository<SearchHistory, Long> {

    /** The user's 20 most recent searches. */
    List<SearchHistory> findTop20ByUserIdOrderBySearchedAtDescIdDesc(Long userId);
}
