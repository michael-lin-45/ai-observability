package com.observability.session;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.BankInputExecutionIdentity;
import java.io.*;
import java.lang.reflect.Type;
import org.springframework.core.MethodParameter;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;
@ControllerAdvice(assignableTypes=SessionEventIngestController.class)
public final class SessionExecutionRawBodyAdvice extends RequestBodyAdviceAdapter {
 private final ObjectMapper mapper;
 public SessionExecutionRawBodyAdvice(ObjectMapper mapper){this.mapper=mapper;}
 @Override public boolean supports(MethodParameter p,Type t,Class<? extends HttpMessageConverter<?>> c){return p.getDeclaringClass()==SessionEventIngestController.class && (p.getMethod().getName().equals("ingest")||p.getMethod().getName().equals("ingestBatch"));}
 @Override public HttpInputMessage beforeBodyRead(HttpInputMessage input,MethodParameter p,Type t,Class<? extends HttpMessageConverter<?>> c)throws IOException{
 byte[] bytes=input.getBody().readAllBytes();
 BankInputExecutionIdentity.checkRaw(bytes,true,p.getMethod().getName().equals("ingestBatch"),mapper);
 return new HttpInputMessage(){public InputStream getBody(){return new ByteArrayInputStream(bytes);}public HttpHeaders getHeaders(){return input.getHeaders();}};
 }
}
