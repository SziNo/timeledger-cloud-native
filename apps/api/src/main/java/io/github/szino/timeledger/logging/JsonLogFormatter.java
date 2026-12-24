package io.github.szino.timeledger.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.event.KeyValuePair;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.StructuredLogFormatter;

/**
 * One JSON object per line on stdout. The field names are part of the platform contract (Loki
 * queries and dashboards use them), so they are written out here instead of taken from a predefined
 * format: {@code timestamp}, {@code level}, {@code logger}, {@code message}, then the MDC entries
 * and the event's key-value pairs (for example the request log's {@code method}, {@code path},
 * {@code status}), and {@code stackTrace} for an exception.
 */
public class JsonLogFormatter implements StructuredLogFormatter<ILoggingEvent> {

  private static final JsonWriter<Object> JSON = JsonWriter.standard();

  @Override
  public String format(ILoggingEvent event) {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("timestamp", Instant.ofEpochMilli(event.getTimeStamp()).toString());
    fields.put("level", event.getLevel().toString());
    fields.put("logger", event.getLoggerName());
    fields.put("message", event.getFormattedMessage());
    fields.putAll(event.getMDCPropertyMap());
    if (event.getKeyValuePairs() != null) {
      for (KeyValuePair pair : event.getKeyValuePairs()) {
        fields.put(pair.key, pair.value);
      }
    }
    IThrowableProxy throwable = event.getThrowableProxy();
    if (throwable != null) {
      // Only in the log, never in an answer to a client.
      fields.put("stackTrace", ThrowableProxyUtil.asString(throwable));
    }
    return JSON.writeToString(fields) + "\n";
  }
}
