package com.observability.ingest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import java.nio.file.Path;
import java.time.Clock;
@Configuration
public class NativeDiagnosticIngressConfiguration {
 @Bean(destroyMethod="close")
 public NativeDiagnosticIngress nativeDiagnosticIngress(ObjectMapper json,ObsSystemRepository systems,ObsSystemProducerRepository producers,
   @Value("${obs.native-diagnostics.enabled:false}") boolean enabled,
   @Value("${OBS_NATIVE_DIAGNOSTIC_SOURCE_FILE:}") String file,
   @Value("${OBS_NATIVE_DIAGNOSTIC_TOKEN:}") String dedicated,
   @Value("${OBS_INGEST_TOKEN:}") String shared){
  return NativeDiagnosticIngress.loadFile(enabled,Clock.systemUTC(),json,enabled?Path.of(file):null,dedicated,shared,systems,producers);
 }
}
