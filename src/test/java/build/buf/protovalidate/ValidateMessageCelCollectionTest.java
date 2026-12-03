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

import build.buf.validate.MessageRules;
import build.buf.validate.Rule;
import build.buf.validate.ValidateProto;
import com.google.protobuf.ByteString;
import com.google.protobuf.DescriptorProtos.DescriptorProto;
import com.google.protobuf.DescriptorProtos.EnumDescriptorProto;
import com.google.protobuf.DescriptorProtos.EnumValueDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto;
import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.DescriptorProtos.MessageOptions;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.FileDescriptor;
import com.google.protobuf.Duration;
import com.google.protobuf.DurationProto;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.Int64Value;
import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import com.google.protobuf.TimestampProto;
import com.google.protobuf.WrappersProto;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** CEL rules that use nested messages of a {@link ValidateMessage} as values. */
public class ValidateMessageCelCollectionTest {
  private final Validator validator = ValidatorFactory.newBuilder().build();

  // Each expression is true for the test data. CEL unwraps a message that ends a select chain, so
  // these check reading and comparing that message, and scalars in lists and maps.
  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "this.target.name == 'alice'",
        "this.items.all(i, i.name.size() > 0)",
        "this.items[0].name == 'alice'",
        "this.by_name.all(k, this.by_name[k].name.size() > 0)",
        "this.items.all(i, has(i.name))",
        "this.items.all(i, !has(i.child))",
        "this.items.map(i, i.name) == ['alice']",
        "this.items.filter(i, i.name == 'alice')[0].name == 'alice'",
        "[this.target][0].name == 'alice'",
        "{'a': this.target}['a'].name == 'alice'",
        "dyn(this.target).name == 'alice'",
        "this.target == this.items[0]",
        "this.target != this.other",
        "this.target in this.items",
        "this.items.exists(i, i == this.target)",
        "this.by_name.exists(k, this.by_name[k] == this.target)",
        "this.items == [this.target]",
        "type(this.target) == test.v1.Inner",
        "this.target.child == test.v1.Inner{}",
        "this.target == this.target",
        "this.target != test.v1.Inner{name: 'bob'}",
        "this.scalars.u32s == [1u]",
        "1u in this.scalars.u32s",
        "this.scalars.es == [1]",
        "this.scalars.bs == [b'a']",
        "this.scalars.fs == [1.5]",
        "this.scalars.by_u32[1u] == 'x'",
        "1u in this.scalars.by_u32",
        "this.scalars.by_i64[1] == 'x'",
        "this.scalars.by_bool[true] == 'x'",
        "this.scalars == this.scalars",
      })
  public void matchesProtobufJava(String expression) {
    Descriptor outer = buildOuterDescriptor(expression);

    String plain = outcome(plainOuter(outer));
    String protobuf = outcome(dynamicOuter(outer));

    assertThat(protobuf).as("protobuf-java").isEqualTo("[]");
    assertThat(plain).as("ValidateMessage").isEqualTo(protobuf);
  }

  // protobuf-java messages get these wrong: cel-java 0.15.0 reads repeated unsigned fields as
  // signed. They pin the correct behavior for other runtimes.
  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "this.scalars.u32s.all(u, u > 0u)",
        "this.scalars.u64s[0] == 18446744073709551615u",
      })
  public void readsUnsignedListElements(String expression) {
    assertThat(outcome(plainOuter(buildOuterDescriptor(expression)))).isEqualTo("[]");
  }

  // Reading a list inside a comprehension once checked and converted the whole list per element.
  @Test
  public void ruleReadsEachFieldOnce() throws Exception {
    Descriptor outer =
        buildOuterDescriptor("this.items.all(i, this.items.exists(j, j.name == i.name))");
    Descriptor inner = outer.getFile().findMessageTypeByName("Inner");
    FieldDescriptor items = outer.findFieldByName("items");
    List<Object> elements = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      elements.add(
          new MapValidateMessage(
              inner, Collections.singletonMap(inner.findFieldByName("name"), "n" + i)));
    }
    MapValidateMessage fields =
        new MapValidateMessage(outer, Collections.singletonMap(items, elements));
    AtomicInteger reads = new AtomicInteger();
    ValidateMessage counting =
        new ValidateMessage() {
          @Override
          public Descriptor getDescriptorForType() {
            return outer;
          }

          @Override
          public boolean hasField(FieldDescriptor field) {
            return fields.hasField(field);
          }

          @Override
          public @Nullable Object getField(FieldDescriptor field) {
            if (field.equals(items)) {
              reads.incrementAndGet();
            }
            return fields.getField(field);
          }
        };

    assertThat(validator.validate(counting).getViolations()).isEmpty();
    assertThat(reads.get()).isLessThan(elements.size());
  }

  // A ValidateMessage's wrapper fields read as scalars, but a protobuf-java message's read as
  // wrapper messages.
  @Test
  public void structEqualsMessageWithWrapperFields() {
    Descriptor inner = buildOuterDescriptor("true").getFile().findMessageTypeByName("Inner");
    Message protobuf =
        DynamicMessage.newBuilder(inner)
            .setField(inner.findFieldByName("w"), Int64Value.of(5))
            .addRepeatedField(inner.findFieldByName("ws"), Int64Value.of(6))
            .build();
    ValidateMessageStruct struct = new ValidateMessageStruct(MapValidateMessage.copyOf(protobuf));

    assertThat(struct).isEqualTo(protobuf);
    assertThat(struct)
        .isNotEqualTo(
            protobuf.toBuilder().setField(inner.findFieldByName("w"), Int64Value.of(7)).build());
  }

  // A CEL message literal for a runtime-built descriptor holds its Timestamp and Duration as
  // DynamicMessages, which CEL doesn't convert to time values.
  @Test
  public void structEqualsMessageWithTimeFields() {
    Descriptor outer =
        buildOuterDescriptor(
            "this.target == test.v1.Inner{ts: timestamp('1970-01-01T00:00:05Z'), d: duration('6s')}"
                + " && this.items[0] == this.target");
    Descriptor inner = outer.getFile().findMessageTypeByName("Inner");
    DynamicMessage protobuf =
        DynamicMessage.newBuilder(inner)
            .setField(inner.findFieldByName("ts"), timeMessage(Timestamp.getDescriptor(), 5))
            .setField(inner.findFieldByName("d"), timeMessage(Duration.getDescriptor(), 6))
            .build();
    Map<FieldDescriptor, Object> fields = new HashMap<>();
    fields.put(outer.findFieldByName("target"), MapValidateMessage.copyOf(protobuf));
    fields.put(
        outer.findFieldByName("items"),
        Collections.singletonList(MapValidateMessage.copyOf(protobuf)));
    ValidateMessageStruct struct = new ValidateMessageStruct(MapValidateMessage.copyOf(protobuf));

    assertThat(struct).isEqualTo(protobuf);
    assertThat(struct)
        .isNotEqualTo(
            protobuf.toBuilder()
                .setField(inner.findFieldByName("d"), timeMessage(Duration.getDescriptor(), 7))
                .build());
    assertThat(outcome(new MapValidateMessage(outer, fields))).isEqualTo("[]");
  }

  // cel-java compares a message literal on the left of == with its own equals, which can't see
  // into a ValidateMessage. This pins that known difference, so a cel-java change shows up here.
  @Test
  public void messageLiteralOnLeftDiffersFromProtobufJava() {
    Descriptor outer = buildOuterDescriptor("test.v1.Inner{name: 'alice'} == this.target");

    assertThat(outcome(dynamicOuter(outer))).isEqualTo("[]");
    assertThat(outcome(plainOuter(outer))).isNotEqualTo("[]");
  }

  private static DynamicMessage timeMessage(Descriptor type, long seconds) {
    return DynamicMessage.newBuilder(type)
        .setField(type.findFieldByName("seconds"), seconds)
        .build();
  }

  // Each call builds new descriptor instances, as a runtime with its own descriptors has.
  @Test
  public void structEqualsMessageWithAnotherDescriptorInstance() {
    Descriptor plainInner = buildOuterDescriptor("true").getFile().findMessageTypeByName("Inner");
    Descriptor protobufInner =
        buildOuterDescriptor("true").getFile().findMessageTypeByName("Inner");
    ValidateMessageStruct struct =
        new ValidateMessageStruct(
            new MapValidateMessage(
                plainInner, Collections.singletonMap(plainInner.findFieldByName("name"), "alice")));

    assertThat(struct)
        .isEqualTo(
            DynamicMessage.newBuilder(protobufInner)
                .setField(protobufInner.findFieldByName("name"), "alice")
                .build());
    assertThat(struct)
        .isNotEqualTo(
            DynamicMessage.newBuilder(protobufInner)
                .setField(protobufInner.findFieldByName("name"), "bob")
                .build());
  }

  private String outcome(Object message) {
    try {
      ValidationResult result =
          message instanceof ValidateMessage
              ? validator.validate((ValidateMessage) message)
              : validator.validate((com.google.protobuf.Message) message);
      return result.getViolations().stream()
          .map(violation -> violation.toProto().getRuleId())
          .collect(Collectors.toList())
          .toString();
    } catch (Exception e) {
      return e.toString();
    }
  }

  private static ValidateMessage plainOuter(Descriptor outer) {
    Descriptor inner = outer.getFile().findMessageTypeByName("Inner");
    FieldDescriptor name = inner.findFieldByName("name");
    // Distinct instances with equal contents, as a runtime adapter returns for each read.
    Map<FieldDescriptor, Object> fields = new HashMap<>();
    fields.put(
        outer.findFieldByName("items"),
        Collections.singletonList(
            new MapValidateMessage(inner, Collections.singletonMap(name, "alice"))));
    fields.put(
        outer.findFieldByName("by_name"),
        Collections.singletonMap(
            "key", new MapValidateMessage(inner, Collections.singletonMap(name, "alice"))));
    fields.put(
        outer.findFieldByName("target"),
        new MapValidateMessage(inner, Collections.singletonMap(name, "alice")));
    fields.put(
        outer.findFieldByName("other"),
        new MapValidateMessage(inner, Collections.singletonMap(name, "bob")));
    Descriptor scalars = outer.getFile().findMessageTypeByName("Scalars");
    Map<FieldDescriptor, Object> scalarFields = new HashMap<>();
    scalarFields.put(scalars.findFieldByName("u32s"), Collections.singletonList(1));
    scalarFields.put(scalars.findFieldByName("u64s"), Collections.singletonList(-1L));
    scalarFields.put(scalars.findFieldByName("es"), Collections.singletonList(1));
    scalarFields.put(
        scalars.findFieldByName("bs"), Collections.singletonList(ByteString.copyFromUtf8("a")));
    scalarFields.put(scalars.findFieldByName("fs"), Collections.singletonList(1.5f));
    scalarFields.put(scalars.findFieldByName("by_u32"), Collections.singletonMap(1, "x"));
    scalarFields.put(scalars.findFieldByName("by_i64"), Collections.singletonMap(1L, "x"));
    scalarFields.put(scalars.findFieldByName("by_bool"), Collections.singletonMap(true, "x"));
    fields.put(outer.findFieldByName("scalars"), new MapValidateMessage(scalars, scalarFields));
    return new MapValidateMessage(outer, fields);
  }

  private static DynamicMessage dynamicScalars(Descriptor scalars) {
    return DynamicMessage.newBuilder(scalars)
        .addRepeatedField(scalars.findFieldByName("u32s"), 1)
        .addRepeatedField(scalars.findFieldByName("u64s"), -1L)
        .addRepeatedField(
            scalars.findFieldByName("es"),
            scalars.getFile().findEnumTypeByName("E").findValueByNumber(1))
        .addRepeatedField(scalars.findFieldByName("bs"), ByteString.copyFromUtf8("a"))
        .addRepeatedField(scalars.findFieldByName("fs"), 1.5f)
        .addRepeatedField(scalars.findFieldByName("by_u32"), entry(scalars, "by_u32", 1))
        .addRepeatedField(scalars.findFieldByName("by_i64"), entry(scalars, "by_i64", 1L))
        .addRepeatedField(scalars.findFieldByName("by_bool"), entry(scalars, "by_bool", true))
        .build();
  }

  private static DynamicMessage entry(Descriptor message, String field, Object key) {
    Descriptor entryType = message.findFieldByName(field).getMessageType();
    return DynamicMessage.newBuilder(entryType)
        .setField(entryType.findFieldByName("key"), key)
        .setField(entryType.findFieldByName("value"), "x")
        .build();
  }

  private static DynamicMessage dynamicOuter(Descriptor outer) {
    Descriptor inner = outer.getFile().findMessageTypeByName("Inner");
    FieldDescriptor name = inner.findFieldByName("name");
    DynamicMessage alice = DynamicMessage.newBuilder(inner).setField(name, "alice").build();
    FieldDescriptor byName = outer.findFieldByName("by_name");
    Descriptor entryType = byName.getMessageType();
    DynamicMessage entry =
        DynamicMessage.newBuilder(entryType)
            .setField(entryType.findFieldByName("key"), "key")
            .setField(entryType.findFieldByName("value"), alice)
            .build();
    return DynamicMessage.newBuilder(outer)
        .addRepeatedField(outer.findFieldByName("items"), alice)
        .addRepeatedField(byName, entry)
        .setField(outer.findFieldByName("target"), alice)
        .setField(
            outer.findFieldByName("other"),
            DynamicMessage.newBuilder(inner).setField(name, "bob").build())
        .setField(
            outer.findFieldByName("scalars"),
            dynamicScalars(outer.getFile().findMessageTypeByName("Scalars")))
        .build();
  }

  private static Descriptor buildOuterDescriptor(String expression) {
    DescriptorProto entry =
        DescriptorProto.newBuilder()
            .setName("ByNameEntry")
            .setOptions(MessageOptions.newBuilder().setMapEntry(true))
            .addField(field("key", 1, FieldDescriptorProto.Type.TYPE_STRING))
            .addField(innerField("value", 2))
            .build();
    Rule rule =
        Rule.newBuilder().setId("rule").setMessage("rule").setExpression(expression).build();
    DescriptorProto outer =
        DescriptorProto.newBuilder()
            .setName("Outer")
            .setOptions(
                MessageOptions.newBuilder()
                    .setExtension(
                        ValidateProto.message, MessageRules.newBuilder().addCel(rule).build()))
            .addNestedType(entry)
            .addField(innerField("items", 1).setLabel(FieldDescriptorProto.Label.LABEL_REPEATED))
            .addField(
                field("by_name", 2, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setLabel(FieldDescriptorProto.Label.LABEL_REPEATED)
                    .setTypeName(".test.v1.Outer.ByNameEntry"))
            .addField(innerField("target", 3))
            .addField(innerField("other", 4))
            .addField(
                field("scalars", 5, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setTypeName(".test.v1.Scalars"))
            .build();
    DescriptorProto scalars =
        DescriptorProto.newBuilder()
            .setName("Scalars")
            .addNestedType(mapEntry("ByU32Entry", FieldDescriptorProto.Type.TYPE_UINT32))
            .addNestedType(mapEntry("ByI64Entry", FieldDescriptorProto.Type.TYPE_INT64))
            .addNestedType(mapEntry("ByBoolEntry", FieldDescriptorProto.Type.TYPE_BOOL))
            .addField(repeated("u32s", 1, FieldDescriptorProto.Type.TYPE_UINT32))
            .addField(repeated("u64s", 2, FieldDescriptorProto.Type.TYPE_UINT64))
            .addField(
                repeated("es", 3, FieldDescriptorProto.Type.TYPE_ENUM).setTypeName(".test.v1.E"))
            .addField(repeated("bs", 4, FieldDescriptorProto.Type.TYPE_BYTES))
            .addField(repeated("fs", 5, FieldDescriptorProto.Type.TYPE_FLOAT))
            .addField(
                repeated("by_u32", 6, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setTypeName(".test.v1.Scalars.ByU32Entry"))
            .addField(
                repeated("by_i64", 7, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setTypeName(".test.v1.Scalars.ByI64Entry"))
            .addField(
                repeated("by_bool", 8, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setTypeName(".test.v1.Scalars.ByBoolEntry"))
            .build();
    EnumDescriptorProto enumType =
        EnumDescriptorProto.newBuilder()
            .setName("E")
            .addValue(EnumValueDescriptorProto.newBuilder().setName("E_UNSPECIFIED").setNumber(0))
            .addValue(EnumValueDescriptorProto.newBuilder().setName("E_ONE").setNumber(1))
            .build();
    DescriptorProto inner =
        DescriptorProto.newBuilder()
            .setName("Inner")
            .addField(field("name", 1, FieldDescriptorProto.Type.TYPE_STRING))
            .addField(innerField("child", 2))
            .addField(
                field("w", 3, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setTypeName(".google.protobuf.Int64Value"))
            .addField(
                field("ws", 4, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setLabel(FieldDescriptorProto.Label.LABEL_REPEATED)
                    .setTypeName(".google.protobuf.Int64Value"))
            .addField(
                field("ts", 5, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setTypeName(".google.protobuf.Timestamp"))
            .addField(
                field("d", 6, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setTypeName(".google.protobuf.Duration"))
            .build();
    try {
      return FileDescriptor.buildFrom(
              FileDescriptorProto.newBuilder()
                  .setName("cel_collections.proto")
                  .setPackage("test.v1")
                  .setSyntax("proto3")
                  .addDependency(ValidateProto.getDescriptor().getName())
                  .addDependency(WrappersProto.getDescriptor().getName())
                  .addDependency(TimestampProto.getDescriptor().getName())
                  .addDependency(DurationProto.getDescriptor().getName())
                  .addEnumType(enumType)
                  .addMessageType(inner)
                  .addMessageType(scalars)
                  .addMessageType(outer)
                  .build(),
              new FileDescriptor[] {
                ValidateProto.getDescriptor(),
                WrappersProto.getDescriptor(),
                TimestampProto.getDescriptor(),
                DurationProto.getDescriptor()
              })
          .findMessageTypeByName("Outer");
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static FieldDescriptorProto.Builder field(
      String name, int number, FieldDescriptorProto.Type type) {
    return FieldDescriptorProto.newBuilder().setName(name).setNumber(number).setType(type);
  }

  private static FieldDescriptorProto.Builder repeated(
      String name, int number, FieldDescriptorProto.Type type) {
    return field(name, number, type).setLabel(FieldDescriptorProto.Label.LABEL_REPEATED);
  }

  private static DescriptorProto mapEntry(String name, FieldDescriptorProto.Type keyType) {
    return DescriptorProto.newBuilder()
        .setName(name)
        .setOptions(MessageOptions.newBuilder().setMapEntry(true))
        .addField(field("key", 1, keyType))
        .addField(field("value", 2, FieldDescriptorProto.Type.TYPE_STRING))
        .build();
  }

  private static FieldDescriptorProto.Builder innerField(String name, int number) {
    return field(name, number, FieldDescriptorProto.Type.TYPE_MESSAGE)
        .setTypeName(".test.v1.Inner");
  }
}
