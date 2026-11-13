package com.observability.ingest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.BankInputExecutionIdentity;
import java.io.*;
import java.lang.reflect.Type;
import org.springframework.core.MethodParameter;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;
@ControllerAdvice(assignableTypes={com.observability.controller.OtlpV1Receiver.class,com.observability.controller.OTLPReceiverController.class})
public final class OtlpExecutionRawBodyAdvice extends RequestBodyAdviceAdapter {
 private final ObjectMapper mapper;
 public OtlpExecutionRawBodyAdvice(ObjectMapper mapper){this.mapper=mapper;}
 @Override public boolean supports(MethodParameter p,Type t,Class<? extends HttpMessageConverter<?>> c){return (p.getDeclaringClass()==com.observability.controller.OtlpV1Receiver.class||p.getDeclaringClass()==com.observability.controller.OTLPReceiverController.class) && (p.getMethod().getName().equals("receiveTraces")||p.getMethod().getName().equals("receiveLogs")) && p.getParameterType()==com.fasterxml.jackson.databind.JsonNode.class;}
 @Override public HttpInputMessage beforeBodyRead(HttpInputMessage input,MethodParameter p,Type t,Class<? extends HttpMessageConverter<?>> c)throws IOException{
 byte[] bytes=input.getBody().readAllBytes();
 BankInputExecutionIdentity.checkRaw(bytes,false,false,mapper);
 return new HttpInputMessage(){public InputStream getBody(){return new ByteArrayInputStream(bytes);}public HttpHeaders getHeaders(){return input.getHeaders();}};
 }
}
