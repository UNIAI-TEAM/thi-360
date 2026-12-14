package vn.unicom.thi360.identity.application.supportgroup;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.infrastructure.JdbcSupportGroupRepository;

@Service
@Transactional
public class SupportGroupAdministration {

    private final JdbcSupportGroupRepository repository;

    public SupportGroupAdministration(JdbcSupportGroupRepository repository) {
        this.repository = repository;
    }

    public SupportGroupRecord create(String nameVi, String nameEn) {
        throw new UnsupportedOperationException("Not yet implemented");
    }

    public SupportGroupRecord rename(UUID id, String nameVi, String nameEn, int expectedVersion) {
        throw new UnsupportedOperationException("Not yet implemented");
    }

    public SupportGroupRecord suspend(UUID id, int expectedVersion) {
        return repository.findRecord(id).orElseThrow();
    }

    public SupportGroupRecord reopen(UUID id, int expectedVersion) {
        throw new UnsupportedOperationException("Not yet implemented");
    }

    public SupportGroupRecord makeIntake(UUID id, int expectedVersion) {
        throw new UnsupportedOperationException("Not yet implemented");
    }
}
