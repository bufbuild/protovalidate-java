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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import build.buf.protovalidate.exceptions.ValidationException;
import build.buf.validate.DurationRules;
import build.buf.validate.FieldRules;
import build.buf.validate.Ignore;
import build.buf.validate.MessageRules;
import build.buf.validate.RepeatedRules;
import build.buf.validate.Rule;
import build.buf.validate.TimestampRules;
import build.buf.validate.ValidateProto;
import com.google.protobuf.DescriptorProtos.DescriptorProto;
import com.google.protobuf.DescriptorProtos.EnumDescriptorProto;
import com.google.protobuf.DescriptorProtos.EnumValueDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldOptions;
import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.DescriptorProtos.MessageOptions;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FileDescriptor;
import com.google.protobuf.Duration;
import com.google.protobuf.DurationProto;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import com.google.protobuf.TimestampProto;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Unset fields with explicit defaults, and violation values, for a {@link ValidateMessage}. */
public class ValidateMessageDefaultsTest {
  private static final FieldRules NO_RULES = FieldRules.getDefaultInstance();

  // Each expression is true for a message with every field unset.
  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "this.e == 2",
        "this.e_implicit == 1",
        "this.b == b'abc'",
        "this.s == 'xyz'",
        "this.i == 7",
      })
  public void unsetFieldsReadExplicitDefaults(String expression) {
    Rule rule =
        Rule.newBuilder().setId("rule").setMessage("rule").setExpression(expression).build();
    Descriptor descriptor =
        build(
            MessageOptions.newBuilder()
                .setExtension(ValidateProto.message, MessageRules.newBuilder().addCel(rule).build())
                .build(),
            NO_RULES,
            NO_RULES);
    Message message = DynamicMessage.getDefaultInstance(descriptor);

    assertThat(violations(true, message)).isEmpty();
    for (boolean nativeRules : new boolean[] {true, false}) {
      assertThat(violations(nativeRules, MapValidateMessage.copyOf(message)))
          .isEqualTo(violations(nativeRules, message));
    }
  }

  // Violations report protobuf-java Timestamp and Duration values as java.time values.
  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void violationValuesMatchProtobufJava(boolean nativeRules) {
    Descriptor descriptor =
        build(
            MessageOptions.getDefaultInstance(),
            FieldRules.newBuilder()
                .setTimestamp(
                    TimestampRules.newBuilder().setGt(Timestamp.newBuilder().setSeconds(100)))
                .build(),
            FieldRules.newBuilder()
                .setDuration(
                    DurationRules.newBuilder().setGt(Duration.newBuilder().setSeconds(100)))
                .build());
    Message message =
        DynamicMessage.newBuilder(descriptor)
            .setField(
                descriptor.findFieldByName("ts"), Timestamp.newBuilder().setSeconds(1).build())
            .setField(descriptor.findFieldByName("d"), Duration.newBuilder().setSeconds(1).build())
            .build();

    List<String> protobuf = violations(nativeRules, message);

    assertThat(protobuf)
        .containsExactly("duration.gt=Duration:PT1S", "timestamp.gt=Instant:1970-01-01T00:00:01Z");
    assertThat(violations(nativeRules, MapValidateMessage.copyOf(message))).isEqualTo(protobuf);
  }

  // List elements are reported as each runtime's own message, as protobuf-java reports them.
  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void listElementViolationValuesAreMessages(boolean nativeRules) throws Exception {
    Descriptor descriptor = build(MessageOptions.getDefaultInstance(), NO_RULES, NO_RULES);
    Message message =
        DynamicMessage.newBuilder(descriptor)
            .addRepeatedField(
                descriptor.findFieldByName("tss"), Timestamp.newBuilder().setSeconds(1).build())
            .build();
    Validator validator =
        ValidatorFactory.newBuilder()
            .withConfig(Config.newBuilder().setEnableNativeRules(nativeRules).build())
            .build();

    Object protobuf = validator.validate(message).getViolations().get(0).getFieldValue().getValue();
    Object plain =
        validator
            .validate(MapValidateMessage.copyOf(message))
            .getViolations()
            .get(0)
            .getFieldValue()
            .getValue();

    assertThat(protobuf).isInstanceOf(Timestamp.class);
    assertThat(plain).isInstanceOf(ValidateMessage.class);
  }

  // A whole list is reported with java.time values, as protobuf-java's ObjectValue reports it.
  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void wholeListViolationValuesMatchProtobufJava(boolean nativeRules) throws Exception {
    Descriptor descriptor = build(MessageOptions.getDefaultInstance(), NO_RULES, NO_RULES);
    Message message =
        DynamicMessage.newBuilder(descriptor)
            .addRepeatedField(
                descriptor.findFieldByName("tss_min"),
                Timestamp.newBuilder().setSeconds(1000).build())
            .build();
    Validator validator = validator(nativeRules);

    Object protobuf = validator.validate(message).getViolations().get(0).getFieldValue().getValue();
    Object plain =
        validator
            .validate(MapValidateMessage.copyOf(message))
            .getViolations()
            .get(0)
            .getFieldValue()
            .getValue();

    assertThat(protobuf).isEqualTo(Collections.singletonList(Instant.ofEpochSecond(1000)));
    assertThat(plain).isEqualTo(protobuf);
  }

  // Converting a value java.time can't hold reports a ValidationException, not a DateTimeException.
  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void outOfRangeTimestampThrowsValidationException(boolean nativeRules) {
    Descriptor descriptor =
        build(
            MessageOptions.getDefaultInstance(),
            FieldRules.newBuilder()
                .setTimestamp(
                    TimestampRules.newBuilder().setGt(Timestamp.newBuilder().setSeconds(100)))
                .build(),
            NO_RULES);
    ValidateMessage message =
        MapValidateMessage.copyOf(
            DynamicMessage.newBuilder(descriptor)
                .setField(
                    descriptor.findFieldByName("ts"),
                    Timestamp.newBuilder().setSeconds(Long.MAX_VALUE).build())
                .build());

    assertThatThrownBy(() -> validator(nativeRules).validate(message))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining("google.protobuf.Timestamp value is out of range");
  }

  private static Validator validator(boolean nativeRules) {
    return ValidatorFactory.newBuilder()
        .withConfig(Config.newBuilder().setEnableNativeRules(nativeRules).build())
        .build();
  }

  private static List<String> violations(boolean nativeRules, Object message) {
    Validator validator =
        ValidatorFactory.newBuilder()
            .withConfig(Config.newBuilder().setEnableNativeRules(nativeRules).build())
            .build();
    try {
      ValidationResult result =
          message instanceof ValidateMessage
              ? validator.validate((ValidateMessage) message)
              : validator.validate((Message) message);
      return result.getViolations().stream()
          .map(violation -> {
            Object value = violation.getFieldValue().getValue();
            return violation.toProto().getRuleId()
                + "="
                + (value == null ? "null" : value.getClass().getSimpleName() + ":" + value);
          })
          .sorted()
          .collect(Collectors.toList());
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static Descriptor build(
      MessageOptions options, FieldRules timestampRules, FieldRules durationRules) {
    EnumDescriptorProto enumType =
        EnumDescriptorProto.newBuilder()
            .setName("E")
            .addValue(EnumValueDescriptorProto.newBuilder().setName("E_ONE").setNumber(1))
            .addValue(EnumValueDescriptorProto.newBuilder().setName("E_TWO").setNumber(2))
            .build();
    DescriptorProto message =
        DescriptorProto.newBuilder()
            .setName("Defaults")
            .setOptions(options)
            .addField(
                field("e", 1, FieldDescriptorProto.Type.TYPE_ENUM)
                    .setTypeName(".test.v1.E")
                    .setDefaultValue("E_TWO"))
            .addField(
                field("e_implicit", 2, FieldDescriptorProto.Type.TYPE_ENUM)
                    .setTypeName(".test.v1.E"))
            .addField(field("b", 3, FieldDescriptorProto.Type.TYPE_BYTES).setDefaultValue("abc"))
            .addField(field("s", 4, FieldDescriptorProto.Type.TYPE_STRING).setDefaultValue("xyz"))
            .addField(field("i", 5, FieldDescriptorProto.Type.TYPE_INT32).setDefaultValue("7"))
            .addField(
                field("ts", 6, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setTypeName(".google.protobuf.Timestamp")
                    .setOptions(rules(timestampRules)))
            .addField(
                field("d", 7, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setTypeName(".google.protobuf.Duration")
                    .setOptions(rules(durationRules)))
            .addField(
                field("tss_min", 9, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setLabel(FieldDescriptorProto.Label.LABEL_REPEATED)
                    .setTypeName(".google.protobuf.Timestamp")
                    .setOptions(
                        rules(
                            FieldRules.newBuilder()
                                .setIgnore(Ignore.IGNORE_IF_ZERO_VALUE)
                                .setRepeated(RepeatedRules.newBuilder().setMinItems(2))
                                .build())))
            .addField(
                field("tss", 8, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setLabel(FieldDescriptorProto.Label.LABEL_REPEATED)
                    .setTypeName(".google.protobuf.Timestamp")
                    .setOptions(
                        rules(
                            FieldRules.newBuilder()
                                .setRepeated(
                                    RepeatedRules.newBuilder()
                                        .setItems(
                                            FieldRules.newBuilder()
                                                .setTimestamp(
                                                    TimestampRules.newBuilder()
                                                        .setGt(
                                                            Timestamp.newBuilder()
                                                                .setSeconds(100)))))
                                .build())))
            .build();
    FileDescriptor[] dependencies = {
      ValidateProto.getDescriptor(), TimestampProto.getDescriptor(), DurationProto.getDescriptor()
    };
    FileDescriptorProto.Builder file =
        FileDescriptorProto.newBuilder()
            .setName("defaults.proto")
            .setPackage("test.v1")
            .setSyntax("proto2")
            .addEnumType(enumType)
            .addMessageType(message);
    for (FileDescriptor dependency : dependencies) {
      file.addDependency(dependency.getName());
    }
    try {
      return FileDescriptor.buildFrom(file.build(), dependencies).findMessageTypeByName("Defaults");
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static FieldDescriptorProto.Builder field(
      String name, int number, FieldDescriptorProto.Type type) {
    return FieldDescriptorProto.newBuilder()
        .setName(name)
        .setNumber(number)
        .setType(type)
        .setLabel(FieldDescriptorProto.Label.LABEL_OPTIONAL);
  }

  private static FieldOptions rules(FieldRules rules) {
    return FieldOptions.newBuilder().setExtension(ValidateProto.field, rules).build();
  }
}
