package com.settlex.repository;

import com.settlex.entity.GroupMember;
import com.settlex.entity.GroupMemberRole;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface GroupMemberRepository extends JpaRepository<GroupMember, Long> {

    Optional<GroupMember> findByGroupIdAndUserId(Long groupId, Long userId);

    boolean existsByGroupIdAndUserId(Long groupId, Long userId);

    List<GroupMember> findByGroupIdOrderByIdAsc(Long groupId);

    List<GroupMember> findByUserId(Long userId);

    long countByGroupIdAndMemberRole(Long groupId, GroupMemberRole memberRole);

    @Query("select m.userId from GroupMember m where m.groupId = :groupId")
    List<Long> findUserIdsByGroupId(@Param("groupId") Long groupId);

    @Query("select m.groupId from GroupMember m where m.userId = :userId")
    List<Long> findGroupIdsByUserId(@Param("userId") Long userId);

    /** Returns rows of [groupId, memberCount] for the given groups. */
    @Query("select m.groupId, count(m) from GroupMember m where m.groupId in :groupIds group by m.groupId")
    List<Object[]> countMembersByGroupIds(@Param("groupIds") Collection<Long> groupIds);

    /** Returns rows of [groupId, userId] for the given groups, ordered by user id. */
    @Query("select m.groupId, m.userId from GroupMember m where m.groupId in :groupIds order by m.userId")
    List<Object[]> findGroupUserPairs(@Param("groupIds") Collection<Long> groupIds);
}
