package com.videosearch.repository;

import com.videosearch.dto.AdminUserResponse;
import com.videosearch.entity.User;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Spring Data writes the SQL for these methods from their names. */
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    /** Every user with the number of videos they own, for the admin. */
    @Query("""
            SELECT new com.videosearch.dto.AdminUserResponse(u.id, u.name, u.email, u.role, u.createdAt, COUNT(v.id))
            FROM User u LEFT JOIN Video v ON v.owner = u
            GROUP BY u.id, u.name, u.email, u.role, u.createdAt
            ORDER BY u.id""")
    List<AdminUserResponse> findAllWithVideoCounts();
}
