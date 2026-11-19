package com.shi.apigw.portal.access;

import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 변경 이력 기록/조회 (사용자·그룹·권한 변경, 게이트웨이 Consumer 변경).
 * 기록은 호출한 트랜잭션이 있으면 거기에 묶이고(변경이 롤백되면 이력도 남지 않는다), 없으면 따로 저장한다.
 */
@Service
public class AuditService {

    private final AuditLogRepository repository;
    private final Clock clock;

    public AuditService(AuditLogRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void record(String actor, String action, String target, String detail) {
        repository.save(new AuditLog(clock.instant(), actor, action, target, detail));
    }

    @Transactional(readOnly = true)
    public List<AccessViews.AuditRow> recent(int limit) {
        int size = Math.max(1, Math.min(limit, 500));
        return repository.findAllByOrderByAtDescIdDesc(PageRequest.of(0, size)).stream()
                .map(AccessViews.AuditRow::of)
                .toList();
    }

    /** "추가: a, b / 제거: c" — 바뀐 것이 없으면 null */
    static String diff(Collection<String> before, Collection<String> after) {
        Set<String> added = new TreeSet<>(after);
        added.removeAll(before);
        Set<String> removed = new TreeSet<>(before);
        removed.removeAll(after);
        if (added.isEmpty() && removed.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (!added.isEmpty()) {
            sb.append("추가: ").append(String.join(", ", added));
        }
        if (!removed.isEmpty()) {
            if (!sb.isEmpty()) {
                sb.append(" / ");
            }
            sb.append("제거: ").append(String.join(", ", removed));
        }
        return sb.toString();
    }
}
