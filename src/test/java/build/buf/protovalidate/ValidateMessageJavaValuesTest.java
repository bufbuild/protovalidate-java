// Copyright 2023-2026 Buf Technologies, Inc.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package build.buf.protovalidate;

import static org.assertj.core.api.Assertions.assertThat;

import build.buf.validate.DurationRules;
import build.buf.validate.FieldRules;
import build.buf.validate.MapRules;
import build.buf.validate.MessageRules;
import build.buf.validate.RepeatedRules;
import build.buf.validate.Rule;
import build.buf.validate.TimestampRules;
import build.buf.validate.ValidateProto;
import com.google.protobuf.DescriptorProtos.DescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldOptions;
import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.DescriptorProtos.MessageOptions;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.FileDescriptor;
import com.google.protobuf.Duration;
import com.google.protobuf.DurationProto;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import com.google.protobuf.TimestampProto;
import com.google.protobuf.WrappersProto;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * {@link ValidateMessage#getField} may return Java values in place of some field types. Each test
 * validates the same contents through protobuf-java and through those Java values, and expects the
 * same violations.
 */
public class ValidateMessageJavaValuesTest {
  private static final Descriptor DESCRIPTOR = buildDescriptor();

  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void validValues(boolean nativeRules) throws Exception {
    Map<String, Object> javaValues = new HashMap<>();
    Map<String, Object> protoValues = new HashMap<>();

    javaValues.put("ts", Instant.ofEpochSecond(1_000_000_000L, 5));
    protoValues.put("ts", timestamp(1_000_000_000L, 5));
    javaValues.put("d", java.time.Duration.ofMillis(-1250));
    protoValues.put("d", Duration.newBuilder().setSeconds(-1).setNanos(-250_000_000).build());
    javaValues.put("rts", Arrays.asList(Instant.ofEpochSecond(1), Instant.ofEpochSecond(2)));
    protoValues.put("rts", Arrays.asList(timestamp(1, 0), timestamp(2, 0)));
    javaValues.put("mts", singletonMap("k", Instant.ofEpochSecond(1_000_000_000L)));
    protoValues.put("mts", singletonMap("k", timestamp(1_000_000_000L, 0)));

    assertThat(violations(nativeRules, protoMessage(protoValues))).isEmpty();
    assertThat(violations(nativeRules, javaMessage(javaValues))).isEmpty();
  }

  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void invalidValues(boolean nativeRules) throws Exception {
    Map<String, Object> javaValues = new HashMap<>();
    Map<String, Object> protoValues = new HashMap<>();

    javaValues.put("ts", Instant.ofEpochSecond(-1));
    protoValues.put("ts", timestamp(-1, 0));
    javaValues.put("d", java.time.Duration.ofSeconds(5));
    protoValues.put("d", Duration.newBuilder().setSeconds(5).build());
    javaValues.put("rts", Arrays.asList(Instant.ofEpochSecond(1), Instant.ofEpochSecond(-1)));
    protoValues.put("rts", Arrays.asList(timestamp(1, 0), timestamp(-1, 0)));
    javaValues.put("mts", singletonMap("k", Instant.ofEpochSecond(-1)));
    protoValues.put("mts", singletonMap("k", timestamp(-1, 0)));

    List<String> expected = violations(nativeRules, protoMessage(protoValues));
    assertThat(expected)
        .containsExactlyInAnyOrder(
            "duration.lt@d",
            "java_values@",
            "timestamp.gt@mts",
            "timestamp.gt@rts",
            "timestamp.gt@ts");
    assertThat(violations(nativeRules, javaMessage(javaValues))).isEqualTo(expected);
  }

  @ParameterizedTest(name = "seconds={0}")
  @ValueSource(longs = {-2, -1, 0, 1})
  public void durationUsesProtobufSigns(long wholeSeconds) {
    java.time.Duration duration = java.time.Duration.ofMillis(wholeSeconds * 1000 - 500);
    Descriptor type = Duration.getDescriptor();
    ValidateMessage message = WellKnownValidateMessage.duration(type, duration);

    long seconds = (Long) message.getField(type.findFieldByName("seconds"));
    int nanos = (Integer) message.getField(type.findFieldByName("nanos"));

    assertThat(seconds == 0 || nanos == 0 || (seconds < 0) == (nanos < 0)).isTrue();
    assertThat(java.time.Duration.ofSeconds(seconds, nanos)).isEqualTo(duration);
  }

  @ParameterizedTest(name = "duration={0}")
  @ValueSource(booleans = {true, false})
  public void javaTimeValuesAreReusedWithoutConversion(boolean duration) {
    Object time = duration ? java.time.Duration.ofMillis(-1250) : Instant.ofEpochSecond(1, 5);
    FieldDescriptor field = DESCRIPTOR.findFieldByName(duration ? "d" : "ts");

    ValidateMessage message = new PlainValue(field, time, false).messageValue();

    assertThat(ValidateMessages.time(message)).isSameAs(time);
  }

  private static List<String> violations(boolean nativeRules, Object message) throws Exception {
    Validator validator =
        ValidatorFactory.newBuilder()
            .withConfig(Config.newBuilder().setEnableNativeRules(nativeRules).build())
            .build();
    ValidationResult result =
        message instanceof Message
            ? validator.validate((Message) message)
            : validator.validate((ValidateMessage) message);
    return result.getViolations().stream()
        .map(violation ->
            violation.toProto().getRuleId()
                + "@"
                + violation.toProto().getField().getElementsList().stream()
                    .map(element -> element.getFieldName())
                    .collect(Collectors.joining(".")))
        .sorted()
        .collect(Collectors.toList());
  }

  private static ValidateMessage javaMessage(Map<String, Object> values) {
    Map<FieldDescriptor, Object> fields = new HashMap<>();
    values.forEach((name, value) -> fields.put(DESCRIPTOR.findFieldByName(name), value));
    return new MapValidateMessage(DESCRIPTOR, fields);
  }

  private static Message protoMessage(Map<String, Object> values) {
    DynamicMessage.Builder builder = DynamicMessage.newBuilder(DESCRIPTOR);
    values.forEach((name, value) -> {
      FieldDescriptor field = DESCRIPTOR.findFieldByName(name);
      if (field.isMapField()) {
        Descriptor entryType = field.getMessageType();
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
          builder.addRepeatedField(
              field,
              DynamicMessage.newBuilder(entryType)
                  .setField(entryType.findFieldByNumber(1), entry.getKey())
                  .setField(entryType.findFieldByNumber(2), entry.getValue())
                  .build());
        }
      } else if (field.isRepeated()) {
        for (Object element : (List<?>) value) {
          builder.addRepeatedField(field, element);
        }
      } else {
        builder.setField(field, value);
      }
    });
    return builder.build();
  }

  private static Timestamp timestamp(long seconds, int nanos) {
    return Timestamp.newBuilder().setSeconds(seconds).setNanos(nanos).build();
  }

  private static Map<Object, Object> singletonMap(Object key, Object value) {
    Map<Object, Object> map = new LinkedHashMap<>();
    map.put(key, value);
    return map;
  }

  private static Descriptor buildDescriptor() {
    String expression =
        String.join(
            " && ",
            "this.ts > timestamp('2000-01-01T00:00:00Z')",
            "this.d == duration('-1.25s')",
            "this.rts.size() == 2",
            "this.mts['k'] > timestamp('2000-01-01T00:00:00Z')");
    Rule messageRule =
        Rule.newBuilder()
            .setId("java_values")
            .setMessage("CEL reads the Java values as their protobuf types")
            .setExpression(expression)
            .build();
    FieldRules timestampAfterEpoch =
        FieldRules.newBuilder()
            .setTimestamp(TimestampRules.newBuilder().setGt(Timestamp.getDefaultInstance()))
            .build();
    DescriptorProto.Builder messageType =
        DescriptorProto.newBuilder()
            .setName("JavaValues")
            .setOptions(
                MessageOptions.newBuilder()
                    .setExtension(
                        ValidateProto.message,
                        MessageRules.newBuilder().addCel(messageRule).build()));
    addField(messageType, "ts", 1, ".google.protobuf.Timestamp", timestampAfterEpoch);
    addField(
        messageType,
        "d",
        2,
        ".google.protobuf.Duration",
        FieldRules.newBuilder()
            .setDuration(DurationRules.newBuilder().setLt(Duration.getDefaultInstance()))
            .build());
    addRepeatedField(
        messageType,
        "rts",
        3,
        ".google.protobuf.Timestamp",
        FieldRules.newBuilder()
            .setRepeated(RepeatedRules.newBuilder().setItems(timestampAfterEpoch))
            .build());
    addMapField(messageType, "mts", 4, ".google.protobuf.Timestamp", timestampAfterEpoch);
    try {
      return FileDescriptor.buildFrom(
              FileDescriptorProto.newBuilder()
                  .setName("java_values.proto")
                  .setPackage("java_values")
                  .setSyntax("proto3")
                  .addDependency("google/protobuf/timestamp.proto")
                  .addDependency("google/protobuf/duration.proto")
                  .addDependency("google/protobuf/wrappers.proto")
                  .addMessageType(messageType)
                  .build(),
              new FileDescriptor[] {
                TimestampProto.getDescriptor(),
                DurationProto.getDescriptor(),
                WrappersProto.getDescriptor()
              })
          .findMessageTypeByName("JavaValues");
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  // A type name starting with "." is a message type; otherwise it names a scalar type.
  private static FieldDescriptorProto.Builder field(String name, int number, String typeName) {
    FieldDescriptorProto.Builder field =
        FieldDescriptorProto.newBuilder().setName(name).setNumber(number);
    if (typeName.startsWith(".")) {
      return field.setType(FieldDescriptorProto.Type.TYPE_MESSAGE).setTypeName(typeName);
    }
    return field.setType(FieldDescriptorProto.Type.valueOf("TYPE_" + typeName.toUpperCase()));
  }

  private static void addField(
      DescriptorProto.Builder message, String name, int number, String typeName, FieldRules rules) {
    message.addField(field(name, number, typeName).setOptions(options(rules)));
  }

  private static void addRepeatedField(
      DescriptorProto.Builder message, String name, int number, String typeName, FieldRules rules) {
    message.addField(
        field(name, number, typeName)
            .setLabel(FieldDescriptorProto.Label.LABEL_REPEATED)
            .setOptions(options(rules)));
  }

  // Adds map<string, typeName> with valueRules on its values.
  private static void addMapField(
      DescriptorProto.Builder message,
      String name,
      int number,
      String typeName,
      FieldRules valueRules) {
    String entryName = Character.toUpperCase(name.charAt(0)) + name.substring(1) + "Entry";
    message.addNestedType(
        DescriptorProto.newBuilder()
            .setName(entryName)
            .setOptions(MessageOptions.newBuilder().setMapEntry(true))
            .addField(field("key", 1, "string"))
            .addField(field("value", 2, typeName)));
    message.addField(
        field(name, number, ".java_values.JavaValues." + entryName)
            .setLabel(FieldDescriptorProto.Label.LABEL_REPEATED)
            .setOptions(
                options(
                    FieldRules.newBuilder()
                        .setMap(MapRules.newBuilder().setValues(valueRules))
                        .build())));
  }

  private static FieldOptions options(FieldRules rules) {
    return FieldOptions.newBuilder().setExtension(ValidateProto.field, rules).build();
  }
}
