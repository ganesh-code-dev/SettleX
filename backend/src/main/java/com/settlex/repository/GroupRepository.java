package com.settlex.repository;

import com.settlex.entity.Group;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface GroupRepository extends JpaRepository<Group, Long> {

    /** Row-level lock (SELECT ... FOR UPDATE) used to serialise membership and settlement changes. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from Group g where g.id = :id")
    Optional<Group> findByIdForUpdate(@Param("id") Long id);

    @Query("""
            select g from Group g
            where exists (select 1 from GroupMember m where m.groupId = g.id and m.userId = :userId)
            order by g.createdAt desc, g.id desc
            """)
    List<Group> findAllForUser(@Param("userId") Long userId);
}
