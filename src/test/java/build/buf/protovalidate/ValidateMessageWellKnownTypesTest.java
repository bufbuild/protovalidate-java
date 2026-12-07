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

import build.buf.validate.AnyRules;
import build.buf.validate.FieldMaskRules;
import build.buf.validate.FieldRules;
import build.buf.validate.MessageRules;
import build.buf.validate.Rule;
import build.buf.validate.ValidateProto;
import com.google.protobuf.Any;
import com.google.protobuf.AnyProto;
import com.google.protobuf.DescriptorProtos.DescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldOptions;
import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.DescriptorProtos.MessageOptions;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FileDescriptor;
import com.google.protobuf.Duration;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.FieldMask;
import com.google.protobuf.FieldMaskProto;
import com.google.protobuf.ListValue;
import com.google.protobuf.Message;
import com.google.protobuf.NullValue;
import com.google.protobuf.Struct;
import com.google.protobuf.StructProto;
import com.google.protobuf.Value;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Well-known types that CEL treats specially, nested in a {@link ValidateMessage}. */
public class ValidateMessageWellKnownTypesTest {
  private static final Any ANY = Any.pack(Duration.newBuilder().setSeconds(1).build());
  private static final Struct STRUCT =
      Struct.newBuilder()
          .putFields("k", number(1))
          .putFields("name", string("x"))
          .putFields(
              "nested",
              Value.newBuilder()
                  .setStructValue(
                      Struct.newBuilder()
                          .putFields("a", Value.newBuilder().setBoolValue(true).build()))
                  .build())
          .putFields(
              "list",
              Value.newBuilder()
                  .setListValue(ListValue.newBuilder().addValues(number(1)).addValues(string("b")))
                  .build())
          .build();

  // Each expression is true for the test data.
  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "this.any == duration('1s')",
        "has(this.any)",
        "this.s['k'] == 1.0",
        "this.s.name == 'x'",
        "this.s.nested.a == true",
        "this.s.list[1] == 'b'",
        "'k' in this.s",
        "size(this.s) == 4",
        "has(this.s.k)",
        "this.s == {'k': 1.0, 'name': 'x', 'nested': {'a': true}, 'list': [1.0, 'b']}",
        "this.v == 'hello'",
        "this.v_null == null",
        "this.v_unset == null",
        "this.vs == [1.0, 'z']",
        "this.vmap['q'] == true",
        "this.lv[0] == 'a'",
        "size(this.lv) == 2",
        "this.lv == ['a', 2.0]",
        "this.fm.paths == ['a.b', 'c']",
        "'c' in this.fm.paths",
      })
  public void celMatchesProtobufJava(String expression) {
    Rule rule =
        Rule.newBuilder().setId("rule").setMessage("rule").setExpression(expression).build();
    Descriptor outer =
        buildOuter(
            MessageOptions.newBuilder()
                .setExtension(ValidateProto.message, MessageRules.newBuilder().addCel(rule).build())
                .build(),
            FieldRules.getDefaultInstance(),
            FieldRules.getDefaultInstance());
    Message message = outerMessage(outer);
    Validator validator = ValidatorFactory.newBuilder().build();

    String protobuf = outcome(validator, message);
    String plain = outcome(validator, MapValidateMessage.copyOf(message));

    assertThat(protobuf).as("protobuf-java").isEqualTo("[]");
    assertThat(plain).as("ValidateMessage").isEqualTo(protobuf);
  }

  // protobuf-java has no depth limit for a message built in memory, so a deep Struct must not
  // hit the wire format's recursion limit when it's copied for CEL.
  @Test
  public void deepStructMatchesProtobufJava() {
    Value value = string("leaf");
    for (int i = 0; i < 150; i++) {
      value = Value.newBuilder().setStructValue(Struct.newBuilder().putFields("a", value)).build();
    }
    Rule rule =
        Rule.newBuilder()
            .setId("rule")
            .setMessage("rule")
            .setExpression("size(this.s) == 1")
            .build();
    Descriptor outer =
        buildOuter(
            MessageOptions.newBuilder()
                .setExtension(ValidateProto.message, MessageRules.newBuilder().addCel(rule).build())
                .build(),
            FieldRules.getDefaultInstance(),
            FieldRules.getDefaultInstance());
    DynamicMessage.Builder builder = DynamicMessage.newBuilder(outer);
    set(builder, "s", value.getStructValue());
    Message message = builder.build();
    Validator validator = ValidatorFactory.newBuilder().build();

    assertThat(outcome(validator, message)).as("protobuf-java").isEqualTo("[]");
    assertThat(outcome(validator, MapValidateMessage.copyOf(message)))
        .as("ValidateMessage")
        .isEqualTo("[]");
  }

  private static Stream<Arguments> standardRules() {
    String duration = ANY.getTypeUrl();
    String other = "type.googleapis.com/google.protobuf.Timestamp";
    return Stream.of(
            Arguments.of(anyRules(AnyRules.newBuilder().addIn(duration)), "[]"),
            Arguments.of(anyRules(AnyRules.newBuilder().addIn(other)), "[any.in]"),
            Arguments.of(anyRules(AnyRules.newBuilder().addNotIn(duration)), "[any.not_in]"),
            Arguments.of(maskRules(FieldMaskRules.newBuilder().addIn("a").addIn("c")), "[]"),
            Arguments.of(maskRules(FieldMaskRules.newBuilder().addIn("c")), "[field_mask.in]"),
            Arguments.of(
                maskRules(FieldMaskRules.newBuilder().addNotIn("a")), "[field_mask.not_in]"),
            Arguments.of(
                maskRules(
                    FieldMaskRules.newBuilder()
                        .setConst(FieldMask.newBuilder().addPaths("a.b").addPaths("c"))),
                "[]"),
            Arguments.of(
                maskRules(
                    FieldMaskRules.newBuilder().setConst(FieldMask.newBuilder().addPaths("c"))),
                "[field_mask.const]"))
        .flatMap(args ->
            Stream.of(true, false)
                .map(nativeRules -> Arguments.of(args.get()[0], args.get()[1], nativeRules)));
  }

  @ParameterizedTest(name = "{0} nativeRules={2}")
  @MethodSource("standardRules")
  public void standardRulesMatchProtobufJava(
      FieldRules rules, String expected, boolean nativeRules) {
    boolean any = rules.hasAny();
    Descriptor outer =
        buildOuter(
            MessageOptions.getDefaultInstance(),
            any ? rules : FieldRules.getDefaultInstance(),
            any ? FieldRules.getDefaultInstance() : rules);
    Message message = outerMessage(outer);
    Validator validator =
        ValidatorFactory.newBuilder()
            .withConfig(Config.newBuilder().setEnableNativeRules(nativeRules).build())
            .build();

    String protobuf = outcome(validator, message);
    String plain = outcome(validator, MapValidateMessage.copyOf(message));

    assertThat(protobuf).as("protobuf-java").isEqualTo(expected);
    assertThat(plain).as("ValidateMessage").isEqualTo(protobuf);
  }

  private static FieldRules anyRules(AnyRules.Builder rules) {
    return FieldRules.newBuilder().setAny(rules).build();
  }

  private static FieldRules maskRules(FieldMaskRules.Builder rules) {
    return FieldRules.newBuilder().setFieldMask(rules).build();
  }

  private static String outcome(Validator validator, Object message) {
    try {
      ValidationResult result =
          message instanceof ValidateMessage
              ? validator.validate((ValidateMessage) message)
              : validator.validate((Message) message);
      return result.getViolations().stream()
          .map(violation -> violation.toProto().getRuleId())
          .sorted()
          .collect(Collectors.toList())
          .toString();
    } catch (Exception e) {
      return e.toString();
    }
  }

  private static Message outerMessage(Descriptor outer) {
    DynamicMessage.Builder builder = DynamicMessage.newBuilder(outer);
    set(builder, "any", ANY);
    set(builder, "s", STRUCT);
    set(builder, "v", string("hello"));
    set(builder, "v_null", Value.newBuilder().setNullValue(NullValue.NULL_VALUE).build());
    set(builder, "lv", ListValue.newBuilder().addValues(string("a")).addValues(number(2)).build());
    set(builder, "fm", FieldMask.newBuilder().addPaths("a.b").addPaths("c").build());
    builder.addRepeatedField(outer.findFieldByName("vs"), number(1));
    builder.addRepeatedField(outer.findFieldByName("vs"), string("z"));
    Descriptor entry = outer.findFieldByName("vmap").getMessageType();
    builder.addRepeatedField(
        outer.findFieldByName("vmap"),
        DynamicMessage.newBuilder(entry)
            .setField(entry.findFieldByName("key"), "q")
            .setField(entry.findFieldByName("value"), Value.newBuilder().setBoolValue(true).build())
            .build());
    return builder.build();
  }

  private static void set(DynamicMessage.Builder builder, String name, Message value) {
    builder.setField(builder.getDescriptorForType().findFieldByName(name), value);
  }

  private static Value number(double value) {
    return Value.newBuilder().setNumberValue(value).build();
  }

  private static Value string(String value) {
    return Value.newBuilder().setStringValue(value).build();
  }

  private static Descriptor buildOuter(
      MessageOptions options, FieldRules anyRules, FieldRules maskRules) {
    DescriptorProto entry =
        DescriptorProto.newBuilder()
            .setName("VmapEntry")
            .setOptions(MessageOptions.newBuilder().setMapEntry(true))
            .addField(
                FieldDescriptorProto.newBuilder()
                    .setName("key")
                    .setNumber(1)
                    .setType(FieldDescriptorProto.Type.TYPE_STRING))
            .addField(messageField("value", 2, "Value"))
            .build();
    DescriptorProto outer =
        DescriptorProto.newBuilder()
            .setName("Outer")
            .setOptions(options)
            .addNestedType(entry)
            .addField(messageField("any", 1, "Any").setOptions(fieldOptions(anyRules)))
            .addField(messageField("s", 2, "Struct"))
            .addField(messageField("v", 3, "Value"))
            .addField(messageField("v_null", 4, "Value"))
            .addField(messageField("v_unset", 5, "Value"))
            .addField(messageField("lv", 6, "ListValue"))
            .addField(messageField("fm", 7, "FieldMask").setOptions(fieldOptions(maskRules)))
            .addField(
                messageField("vs", 8, "Value").setLabel(FieldDescriptorProto.Label.LABEL_REPEATED))
            .addField(
                FieldDescriptorProto.newBuilder()
                    .setName("vmap")
                    .setNumber(9)
                    .setLabel(FieldDescriptorProto.Label.LABEL_REPEATED)
                    .setType(FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setTypeName(".test.v1.Outer.VmapEntry"))
            .build();
    FileDescriptor[] dependencies = {
      ValidateProto.getDescriptor(),
      AnyProto.getDescriptor(),
      StructProto.getDescriptor(),
      FieldMaskProto.getDescriptor()
    };
    FileDescriptorProto.Builder file =
        FileDescriptorProto.newBuilder()
            .setName("well_known.proto")
            .setPackage("test.v1")
            .setSyntax("proto3")
            .addMessageType(outer);
    for (FileDescriptor dependency : dependencies) {
      file.addDependency(dependency.getName());
    }
    try {
      return FileDescriptor.buildFrom(file.build(), dependencies).findMessageTypeByName("Outer");
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static FieldDescriptorProto.Builder messageField(String name, int number, String type) {
    return FieldDescriptorProto.newBuilder()
        .setName(name)
        .setNumber(number)
        .setType(FieldDescriptorProto.Type.TYPE_MESSAGE)
        .setTypeName(".google.protobuf." + type);
  }

  private static FieldOptions fieldOptions(FieldRules rules) {
    return FieldOptions.newBuilder().setExtension(ValidateProto.field, rules).build();
  }
}
