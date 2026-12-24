package com.observability.repository;

import com.observability.model.ObsSystemCapability;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SystemCapabilityRepository extends JpaRepository<ObsSystemCapability, Long> {

    List<ObsSystemCapability> findBySystemKeyOrderByCapabilityCodeAsc(String systemKey);

    List<ObsSystemCapability> findBySystemKeyIn(Collection<String> systemKeys);

    Optional<ObsSystemCapability> findBySystemKeyAndCapabilityCodeAndCapabilityVersion(
            String systemKey, String capabilityCode, String capabilityVersion);

    List<ObsSystemCapability> findAllByOrderBySystemKeyAscCapabilityCodeAsc();
}
