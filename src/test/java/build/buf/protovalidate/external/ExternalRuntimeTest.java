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

package build.buf.protovalidate.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import build.buf.protovalidate.Config;
import build.buf.protovalidate.ValidateMessage;
import build.buf.protovalidate.ValidationResult;
import build.buf.protovalidate.Validator;
import build.buf.protovalidate.ValidatorFactory;
import build.buf.protovalidate.exceptions.ValidationException;
import build.buf.validate.BytesRules;
import build.buf.validate.EnumRules;
import build.buf.validate.FieldRules;
import build.buf.validate.FloatRules;
import build.buf.validate.Ignore;
import build.buf.validate.Int32Rules;
import build.buf.validate.MapRules;
import build.buf.validate.OneofRules;
import build.buf.validate.RepeatedRules;
import build.buf.validate.StringRules;
import build.buf.validate.UInt32Rules;
import build.buf.validate.UInt64Rules;
import build.buf.validate.ValidateProto;
import com.google.protobuf.ByteString;
import com.google.protobuf.DescriptorProtos.DescriptorProto;
import com.google.protobuf.DescriptorProtos.EnumDescriptorProto;
import com.google.protobuf.DescriptorProtos.EnumValueDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto.Label;
import com.google.protobuf.DescriptorProtos.FieldOptions;
import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.DescriptorProtos.MessageOptions;
import com.google.protobuf.DescriptorProtos.OneofDescriptorProto;
import com.google.protobuf.DescriptorProtos.OneofOptions;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.FileDescriptor;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.UnknownFieldSet;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ExternalRuntimeTest {
  @Test
  void legacyValidatorRemainsImplementable() throws Exception {
    Validator legacy = message -> ValidationResult.EMPTY;
    Descriptor descriptor =
        descriptor(field("s", FieldDescriptorProto.Type.TYPE_STRING, FieldRules.newBuilder()));
    ExternalMessage message = message(descriptor, "s", "abc");
    assertThat(legacy.validate(toProtobuf(message))).isSameAs(ValidationResult.EMPTY);
    assertThatThrownBy(() -> legacy.validate(message))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining("unsupported");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void mapCardinality(boolean nativeRules) throws Exception {
    Descriptor descriptor =
        descriptor(
            field(
                    "values",
                    FieldDescriptorProto.Type.TYPE_MESSAGE,
                    FieldRules.newBuilder()
                        .setMap(MapRules.newBuilder().setMinPairs(1).setMaxPairs(1)))
                .setTypeName(".external.Record.Entry")
                .setLabel(Label.LABEL_REPEATED),
            mapEntry(FieldDescriptorProto.Type.TYPE_INT32));
    for (int size = 0; size <= 2; size++) {
      Map<String, Object> entries = new HashMap<>();
      for (int i = 0; i < size; i++) {
        entries.put("key" + i, i);
      }
      assertParity(nativeRules, message(descriptor, "values", entries), size == 1 ? 0 : 1);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void integerEnums(boolean nativeRules) throws Exception {
    Descriptor descriptor =
        descriptor(
            field(
                    "kind",
                    FieldDescriptorProto.Type.TYPE_ENUM,
                    FieldRules.newBuilder()
                        .setEnum(EnumRules.newBuilder().setDefinedOnly(true).addNotIn(-1)))
                .setTypeName(".external.Record.Kind"));
    for (int number : new int[] {0, 1, 2, -1}) {
      assertParity(
          nativeRules, message(descriptor, "kind", number), number < 0 ? 2 : number == 2 ? 1 : 0);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void ignoreZeroScalarItems(boolean nativeRules) throws Exception {
    assertIgnoredItems(
        nativeRules,
        FieldDescriptorProto.Type.TYPE_INT32,
        FieldRules.newBuilder().setInt32(Int32Rules.newBuilder().setConst(1)),
        0,
        1,
        2);
    assertIgnoredItems(
        nativeRules,
        FieldDescriptorProto.Type.TYPE_ENUM,
        FieldRules.newBuilder().setEnum(EnumRules.newBuilder().setConst(1)),
        0,
        1,
        2);
    assertIgnoredItems(
        nativeRules,
        FieldDescriptorProto.Type.TYPE_UINT32,
        FieldRules.newBuilder().setUint32(UInt32Rules.newBuilder().setConst(1)),
        0,
        1,
        -1);
    assertIgnoredItems(
        nativeRules,
        FieldDescriptorProto.Type.TYPE_UINT64,
        FieldRules.newBuilder().setUint64(UInt64Rules.newBuilder().setConst(1)),
        0L,
        1L,
        -1L);
    assertIgnoredItems(
        nativeRules,
        FieldDescriptorProto.Type.TYPE_FLOAT,
        FieldRules.newBuilder().setFloat(FloatRules.newBuilder().setConst(1)),
        0F,
        1F,
        2F);
    assertIgnoredItems(
        nativeRules,
        FieldDescriptorProto.Type.TYPE_BYTES,
        FieldRules.newBuilder()
            .setBytes(BytesRules.newBuilder().setConst(ByteString.copyFromUtf8("a"))),
        ByteString.EMPTY,
        ByteString.copyFromUtf8("a"),
        ByteString.copyFromUtf8("b"));
  }

  private static void assertIgnoredItems(
      boolean nativeRules,
      FieldDescriptorProto.Type type,
      FieldRules.Builder itemRules,
      Object zero,
      Object valid,
      Object invalid)
      throws Exception {
    FieldDescriptorProto.Builder items =
        field(
                "items",
                type,
                FieldRules.newBuilder()
                    .setRepeated(
                        RepeatedRules.newBuilder()
                            .setItems(itemRules.setIgnore(Ignore.IGNORE_IF_ZERO_VALUE))))
            .setLabel(Label.LABEL_REPEATED);
    if (type == FieldDescriptorProto.Type.TYPE_ENUM) {
      items.setTypeName(".external.Record.Kind");
    }
    assertParity(
        nativeRules, message(descriptor(items), "items", Arrays.asList(zero, valid, invalid)), 1);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void ignoreEmptyMessageItems(boolean nativeRules) throws Exception {
    Descriptor descriptor =
        descriptor(
            field(
                    "items",
                    FieldDescriptorProto.Type.TYPE_MESSAGE,
                    FieldRules.newBuilder()
                        .setRepeated(
                            RepeatedRules.newBuilder()
                                .setItems(
                                    FieldRules.newBuilder()
                                        .setIgnore(Ignore.IGNORE_IF_ZERO_VALUE))))
                .setTypeName(".external.Record.Inner")
                .setLabel(Label.LABEL_REPEATED));
    Descriptor inner = descriptor.findNestedTypeByName("Inner");
    assertParity(
        nativeRules,
        message(
            descriptor,
            "items",
            Collections.singletonList(new ExternalMessage(inner, Collections.emptyMap()))),
        0);
    for (String value : new String[] {"", "x", "abc"}) {
      assertParity(
          nativeRules,
          message(descriptor, "items", Collections.singletonList(message(inner, "s", value))),
          value.equals("x") ? 1 : 0);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void ignoreEmptyMessageMapValues(boolean nativeRules) throws Exception {
    Descriptor descriptor =
        descriptor(
            field(
                    "values",
                    FieldDescriptorProto.Type.TYPE_MESSAGE,
                    FieldRules.newBuilder()
                        .setMap(
                            MapRules.newBuilder()
                                .setValues(
                                    FieldRules.newBuilder()
                                        .setIgnore(Ignore.IGNORE_IF_ZERO_VALUE))))
                .setTypeName(".external.Record.Entry")
                .setLabel(Label.LABEL_REPEATED),
            mapEntry(FieldDescriptorProto.Type.TYPE_MESSAGE));
    Descriptor inner = descriptor.findNestedTypeByName("Inner");
    for (String value : new String[] {"", "x", "abc"}) {
      assertParity(
          nativeRules,
          message(
              descriptor, "values", Collections.singletonMap("key", message(inner, "s", value))),
          value.equals("x") ? 1 : 0);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void unknownFieldsPreventIgnoringMessages(boolean nativeRules) throws Exception {
    Descriptor descriptor =
        descriptor(
            field(
                    "items",
                    FieldDescriptorProto.Type.TYPE_MESSAGE,
                    FieldRules.newBuilder()
                        .setRepeated(
                            RepeatedRules.newBuilder()
                                .setItems(
                                    FieldRules.newBuilder()
                                        .setIgnore(Ignore.IGNORE_IF_ZERO_VALUE))))
                .setTypeName(".external.Record.Inner")
                .setLabel(Label.LABEL_REPEATED));
    ExternalMessage inner =
        new ExternalMessage(
            descriptor.findNestedTypeByName("Inner"),
            Collections.emptyMap(),
            UnknownFieldSet.newBuilder()
                .addField(100, UnknownFieldSet.Field.newBuilder().addVarint(1).build())
                .build());
    assertParity(nativeRules, message(descriptor, "items", Collections.singletonList(inner)), 1);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void explicitPresencePreventsIgnoringMessages(boolean nativeRules) throws Exception {
    Descriptor descriptor =
        descriptor(
            field(
                    "items",
                    FieldDescriptorProto.Type.TYPE_MESSAGE,
                    FieldRules.newBuilder()
                        .setRepeated(
                            RepeatedRules.newBuilder()
                                .setItems(
                                    FieldRules.newBuilder()
                                        .setIgnore(Ignore.IGNORE_IF_ZERO_VALUE))))
                .setTypeName(".external.Record.OptionalInner")
                .setLabel(Label.LABEL_REPEATED),
            DescriptorProto.newBuilder()
                .setName("OptionalInner")
                .addOneofDecl(OneofDescriptorProto.newBuilder().setName("_s"))
                .addField(
                    field(
                            "s",
                            FieldDescriptorProto.Type.TYPE_STRING,
                            FieldRules.newBuilder()
                                .setString(StringRules.newBuilder().setMinLen(3)))
                        .setProto3Optional(true)
                        .setOneofIndex(0))
                .build());
    Descriptor inner = descriptor.findNestedTypeByName("OptionalInner");
    assertParity(
        nativeRules,
        message(
            descriptor,
            "items",
            Collections.singletonList(new ExternalMessage(inner, Collections.emptyMap()))),
        0);
    assertParity(
        nativeRules,
        message(descriptor, "items", Collections.singletonList(message(inner, "s", ""))),
        1);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void oneofDefaultValuesArePresent(boolean nativeRules) throws Exception {
    Descriptor descriptor =
        descriptor(
            field("s", FieldDescriptorProto.Type.TYPE_STRING, FieldRules.newBuilder())
                .setOneofIndex(0));
    ExternalMessage empty = new ExternalMessage(descriptor, Collections.emptyMap());
    ExternalMessage populated = message(descriptor, "s", "");
    assertThat(empty.getOneofFieldDescriptor(descriptor.getOneofs().get(0))).isNull();
    assertThat(populated.getOneofFieldDescriptor(descriptor.getOneofs().get(0)))
        .isEqualTo(descriptor.findFieldByName("s"));
    assertParity(nativeRules, empty, 1);
    assertParity(nativeRules, populated, 0);
  }

  private static void assertParity(boolean nativeRules, ExternalMessage message, int violations)
      throws Exception {
    Validator validator =
        ValidatorFactory.newBuilder()
            .withConfig(Config.newBuilder().setEnableNativeRules(nativeRules).build())
            .build();
    ValidationResult expected = validator.validate(toProtobuf(message));
    assertThat(expected.getViolations()).hasSize(violations);
    ValidationResult actual = validator.validate(message);
    assertThat(actual.getViolations().stream().map(it -> it.toProto()).collect(Collectors.toList()))
        .containsExactlyInAnyOrderElementsOf(
            expected.getViolations().stream().map(it -> it.toProto()).collect(Collectors.toList()));
  }

  private static ExternalMessage message(Descriptor descriptor, String field, Object value) {
    return new ExternalMessage(descriptor, Collections.singletonMap(field, value));
  }

  private static FieldDescriptorProto.Builder field(
      String name, FieldDescriptorProto.Type type, FieldRules.Builder rules) {
    return FieldDescriptorProto.newBuilder()
        .setName(name)
        .setNumber(1)
        .setType(type)
        .setOptions(FieldOptions.newBuilder().setExtension(ValidateProto.field, rules.build()));
  }

  private static DescriptorProto mapEntry(FieldDescriptorProto.Type valueType) {
    FieldDescriptorProto.Builder value =
        FieldDescriptorProto.newBuilder().setName("value").setNumber(2).setType(valueType);
    if (valueType == FieldDescriptorProto.Type.TYPE_MESSAGE) {
      value.setTypeName(".external.Record.Inner");
    }
    return DescriptorProto.newBuilder()
        .setName("Entry")
        .setOptions(MessageOptions.newBuilder().setMapEntry(true))
        .addField(
            FieldDescriptorProto.newBuilder()
                .setName("key")
                .setNumber(1)
                .setType(FieldDescriptorProto.Type.TYPE_STRING))
        .addField(value)
        .build();
  }

  private static Descriptor descriptor(
      FieldDescriptorProto.Builder field, DescriptorProto... nested) throws Exception {
    DescriptorProto.Builder record =
        DescriptorProto.newBuilder()
            .setName("Record")
            .addField(field)
            .addEnumType(
                EnumDescriptorProto.newBuilder()
                    .setName("Kind")
                    .addValue(EnumValueDescriptorProto.newBuilder().setName("ZERO").setNumber(0))
                    .addValue(EnumValueDescriptorProto.newBuilder().setName("ONE").setNumber(1)))
            .addNestedType(
                DescriptorProto.newBuilder()
                    .setName("Inner")
                    .addField(
                        field(
                            "s",
                            FieldDescriptorProto.Type.TYPE_STRING,
                            FieldRules.newBuilder()
                                .setString(StringRules.newBuilder().setMinLen(3)))));
    for (DescriptorProto type : nested) {
      record.addNestedType(type);
    }
    if (field.hasOneofIndex()) {
      record.addOneofDecl(
          OneofDescriptorProto.newBuilder()
              .setName("choice")
              .setOptions(
                  OneofOptions.newBuilder()
                      .setExtension(
                          ValidateProto.oneof, OneofRules.newBuilder().setRequired(true).build())));
    }
    return FileDescriptor.buildFrom(
            FileDescriptorProto.newBuilder()
                .setName("external.proto")
                .setPackage("external")
                .setSyntax("proto3")
                .addMessageType(record)
                .build(),
            new FileDescriptor[0])
        .findMessageTypeByName("Record");
  }

  private static DynamicMessage toProtobuf(ExternalMessage message) {
    DynamicMessage.Builder builder = DynamicMessage.newBuilder(message.descriptor);
    message.fields.forEach((name, value) -> {
      FieldDescriptor field = message.descriptor.findFieldByName(name);
      if (field.isMapField()) {
        Descriptor entryType = field.getMessageType();
        ((Map<?, ?>) value)
            .forEach((key, item) ->
                builder.addRepeatedField(
                    field,
                    DynamicMessage.newBuilder(entryType)
                        .setField(entryType.findFieldByNumber(1), key)
                        .setField(
                            entryType.findFieldByNumber(2),
                            protobufValue(entryType.findFieldByNumber(2), item))
                        .build()));
      } else if (field.isRepeated()) {
        for (Object item : (List<?>) value) {
          builder.addRepeatedField(field, protobufValue(field, item));
        }
      } else {
        builder.setField(field, protobufValue(field, value));
      }
    });
    return builder.setUnknownFields(message.unknownFields).build();
  }

  private static Object protobufValue(FieldDescriptor field, Object value) {
    if (value instanceof ExternalMessage) {
      return toProtobuf((ExternalMessage) value);
    }
    if (field.getJavaType() == FieldDescriptor.JavaType.ENUM) {
      return field.getEnumType().findValueByNumberCreatingIfUnknown((Integer) value);
    }
    return value;
  }

  private static final class ExternalMessage implements ValidateMessage {
    private final Descriptor descriptor;
    private final Map<String, Object> fields;
    private final UnknownFieldSet unknownFields;

    ExternalMessage(Descriptor descriptor, Map<String, Object> fields) {
      this(descriptor, fields, UnknownFieldSet.getDefaultInstance());
    }

    ExternalMessage(
        Descriptor descriptor, Map<String, Object> fields, UnknownFieldSet unknownFields) {
      this.descriptor = descriptor;
      this.fields = fields;
      this.unknownFields = unknownFields;
    }

    @Override
    public Descriptor getDescriptorForType() {
      return descriptor;
    }

    @Override
    public boolean isEmpty() {
      return unknownFields.asMap().isEmpty() && ValidateMessage.super.isEmpty();
    }

    @Override
    public boolean hasField(FieldDescriptor field) {
      Object value = fields.get(field.getName());
      if (value == null) {
        return false;
      }
      if (value instanceof Map) {
        return !((Map<?, ?>) value).isEmpty();
      }
      if (value instanceof List) {
        return !((List<?>) value).isEmpty();
      }
      if (field.hasPresence()) {
        return true;
      }
      Object defaultValue =
          field.getJavaType() == FieldDescriptor.JavaType.ENUM
              ? field.getEnumType().getValues().get(0).getNumber()
              : field.getDefaultValue();
      return !value.equals(defaultValue);
    }

    @Override
    public @Nullable Object getField(FieldDescriptor field) {
      return fields.get(field.getName());
    }
  }
}
