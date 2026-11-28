package com.observability.controller;

import com.observability.display.DisplayConfigConflictException;
import com.observability.display.DisplayConfigDocument;
import com.observability.display.DisplayConfigService;
import com.observability.dto.ApiResponse;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DisplayConfigControllerV2Test {

    @Test
    void capabilitiesEndpointAdvertisesV2SupportAndRequiresReadAuthority() throws Exception {
        DisplayConfigService service = mock(DisplayConfigService.class);
        DisplayConfigController controller = new DisplayConfigController(service);

        ApiResponse<Map<String, Object>> response = controller.capabilities();
        assertThat(response.getCode()).isZero();
        assertThat(response.getData())
                .containsEntry("schemaVersions", List.of(1, 2))
                .containsEntry("bilingualAliases", true)
                .containsEntry("versionCheckedSave", true);

        Method getMethod = DisplayConfigController.class.getMethod("get");
        Method capabilitiesMethod = DisplayConfigController.class.getMethod("capabilities");
        Method putMethod = DisplayConfigController.class.getMethod("put", DisplayConfigDocument.class);
        assertThat(getMethod.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("hasAuthority('OBS_DISPLAY_CONFIG_READ')");
        assertThat(capabilitiesMethod.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("hasAuthority('OBS_DISPLAY_CONFIG_READ')");
        assertThat(putMethod.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("hasAuthority('OBS_DISPLAY_CONFIG_WRITE')");
    }

    @Test
    void putMapsVersionConflictTo409AndValidationFailureTo400() {
        DisplayConfigService service = mock(DisplayConfigService.class);
        DisplayConfigController controller = new DisplayConfigController(service);
        DisplayConfigDocument doc = new DisplayConfigDocument(2, 1, null, null);

        when(service.save(doc))
                .thenThrow(new DisplayConfigConflictException())
                .thenThrow(new IllegalArgumentException("unsupported display schema"));

        ApiResponse<DisplayConfigDocument> conflict = controller.put(doc);
        assertThat(conflict.getCode()).isEqualTo(409);
        assertThat(conflict.getMessage()).contains("version conflict");

        ApiResponse<DisplayConfigDocument> badRequest = controller.put(doc);
        assertThat(badRequest.getCode()).isEqualTo(400);
        assertThat(badRequest.getMessage()).contains("unsupported display schema");
    }
}
