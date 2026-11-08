import com.fasterxml.jackson.databind.ObjectMapper;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.common.v1.KeyValue;
import java.nio.file.*;import java.util.*;import java.io.*;import java.util.zip.GZIPInputStream;
public final class QueryAdmissionMetricSnapshot {
 static Map<String,String> attrs(List<KeyValue> values){var map=new TreeMap<String,String>();for(var value:values)map.put(value.getKey(),value.getValue().getStringValue());return map;}
 public static void main(String[] args)throws Exception{
  var json=new ObjectMapper();var receipt=json.readValue(Files.readAllBytes(Path.of(args[0])),Map.class);var rows=new ArrayList<Map<String,Object>>();var models=new TreeMap<String,Long>();long request=0,root=0,handoff=0,query=0;double sum=0;
  for(var object:(List<?>)receipt.get("forwarded")){
   var frame=(Map<?,?>)object;if(!"/v1/metrics".equals(frame.get("path")))continue;
   if(((Number)frame.get("backendStatus")).intValue()!=200)throw new AssertionError("OTLP_REJECTED");
   byte[] raw=Files.readAllBytes(Path.of(args[1],frame.get("number")+"-request.bin"));if("gzip".equals(frame.get("encoding")))try(var stream=new GZIPInputStream(new ByteArrayInputStream(raw))){raw=stream.readAllBytes();}
   var message=ExportMetricsServiceRequest.parseFrom(raw);
   for(var rm:message.getResourceMetricsList())for(var sm:rm.getScopeMetricsList())for(var metric:sm.getMetricsList()){
    String name=metric.getName();var resource=attrs(rm.getResource().getAttributesList());
    if(metric.hasSum()&&Set.of("ai.agent.http.request.count","ai.agent.run.count","ai.agent.handoff.user.initiated.count").contains(name)){
     if(!metric.getSum().getIsMonotonic()||!metric.getSum().getAggregationTemporality().name().equals("AGGREGATION_TEMPORALITY_DELTA"))throw new AssertionError("COUNTER_CONTRACT");
     for(var point:metric.getSum().getDataPointsList()){
      long v=point.hasAsInt()?point.getAsInt():(long)point.getAsDouble();if(name.equals("ai.agent.http.request.count"))request+=v;else if(name.equals("ai.agent.run.count"))root+=v;else handoff+=v;
      rows.add(Map.of("number",frame.get("number"),"metric",name,"resource",resource,"scope",sm.getScope().getName(),"attrs",attrs(point.getAttributesList()),"value",v));
     }
    }
    if(metric.hasHistogram()&&name.equals("ai.agent.turn.server.duration")){
     if(!metric.getUnit().equals("ms")||!metric.getHistogram().getAggregationTemporality().name().equals("AGGREGATION_TEMPORALITY_DELTA"))throw new AssertionError("QUERY_TIMER_CONTRACT");
     for(var point:metric.getHistogram().getDataPointsList()){
      query+=point.getCount();sum+=point.getSum();rows.add(Map.of("number",frame.get("number"),"metric",name,"resource",resource,"scope",sm.getScope().getName(),"attrs",attrs(point.getAttributesList()),"count",point.getCount(),"sum",point.getSum(),"bounds",point.getExplicitBoundsList(),"buckets",point.getBucketCountsList()));
     }
    }
    if(metric.hasHistogram()&&name.equals("gen_ai.client.operation.duration")){
     if(!metric.getHistogram().getAggregationTemporality().name().equals("AGGREGATION_TEMPORALITY_CUMULATIVE"))throw new AssertionError("MODEL_TEMPORALITY");
     for(var point:metric.getHistogram().getDataPointsList())models.put(resource.toString()+sm.getScope().getName()+attrs(point.getAttributesList())+point.getStartTimeUnixNano(),point.getCount());
    }
   }
  }
  long calls=models.values().stream().mapToLong(Long::longValue).sum();Files.writeString(Path.of(args[2]),json.writerWithDefaultPrettyPrinter().writeValueAsString(Map.of("requests",request,"rootBirths",root,"handoffs",handoff,"queryCount",query,"querySumMs",sum,"modelCalls",calls,"rows",rows)),StandardOpenOption.CREATE_NEW);
 }
}
