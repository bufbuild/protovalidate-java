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

import build.buf.validate.BytesRules;
import build.buf.validate.FieldRules;
import build.buf.validate.ValidateProto;
import com.google.protobuf.BoolValue;
import com.google.protobuf.ByteString;
import com.google.protobuf.BytesValue;
import com.google.protobuf.DescriptorProtos.DescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldOptions;
import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.FileDescriptor;
import com.google.protobuf.DoubleValue;
import com.google.protobuf.FloatValue;
import com.google.protobuf.Int32Value;
import com.google.protobuf.Int64Value;
import com.google.protobuf.Message;
import com.google.protobuf.StringValue;
import com.google.protobuf.Struct;
import com.google.protobuf.UInt32Value;
import java.util.Collections;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

public class ValidateMessageConverterTest {
  private static Stream<Arguments> wrongTypes() {
    return Stream.of(
        Arguments.of(field(Int32Value.getDescriptor(), "value"), 1L),
        Arguments.of(field(UInt32Value.getDescriptor(), "value"), 1L),
        Arguments.of(field(Int64Value.getDescriptor(), "value"), 1),
        Arguments.of(field(FloatValue.getDescriptor(), "value"), 1.0d),
        Arguments.of(field(DoubleValue.getDescriptor(), "value"), 1.0f),
        Arguments.of(field(BoolValue.getDescriptor(), "value"), "true"),
        Arguments.of(field(StringValue.getDescriptor(), "value"), 1),
        Arguments.of(field(FieldDescriptorProto.getDescriptor(), "type"), "TYPE_INT32"),
        Arguments.of(
            field(FieldDescriptorProto.getDescriptor(), "options"),
            FieldOptions.getDefaultInstance()),
        Arguments.of(field(DescriptorProto.getDescriptor(), "field"), Collections.emptySet()),
        // protobuf-java returns map fields as a list of entries; the plain API wants a Map.
        Arguments.of(field(Struct.getDescriptor(), "fields"), Collections.emptyList()),
        Arguments.of(
            field(DescriptorProto.getDescriptor(), "reserved_name"), Collections.singletonList(1)),
        Arguments.of(
            field(DescriptorProto.getDescriptor(), "reserved_name"),
            Collections.singletonList(null)),
        Arguments.of(
            field(Struct.getDescriptor(), "fields"), Collections.singletonMap("key", null)));
  }

  @ParameterizedTest(name = "{0} = {1}")
  @MethodSource("wrongTypes")
  public void rejectsWrongType(FieldDescriptor field, Object value) {
    assertThatThrownBy(() -> ValidateMessageConverter.toMessage(new OneField(field, value)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("field \"" + field.getFullName() + "\" has an invalid value");
  }

  @Test
  public void acceptsDocumentedTypes() {
    FieldDescriptor enumField = field(FieldDescriptorProto.getDescriptor(), "type");
    Object enumValue = FieldDescriptorProto.Type.TYPE_INT32.getValueDescriptor();
    Object number = FieldDescriptorProto.Type.TYPE_INT32.getNumber();
    FieldDescriptor bytesField = field(BytesValue.getDescriptor(), "value");

    assertThat(convert(enumField, number)).isEqualTo(enumValue);
    assertThat(convert(enumField, enumValue)).isEqualTo(enumValue);
    assertThat(convert(bytesField, ByteString.copyFromUtf8("a")))
        .isEqualTo(ByteString.copyFromUtf8("a"));
    assertThat(convert(bytesField, new byte[] {'a'})).isEqualTo(ByteString.copyFromUtf8("a"));
  }

  // Native rules read bytes as ByteString, so a byte[] once failed only with native rules on.
  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void validatesByteArrayBytes(boolean nativeRules) throws Exception {
    FieldDescriptorProto data =
        FieldDescriptorProto.newBuilder()
            .setName("data")
            .setNumber(1)
            .setType(FieldDescriptorProto.Type.TYPE_BYTES)
            .setOptions(
                FieldOptions.newBuilder()
                    .setExtension(
                        ValidateProto.field,
                        FieldRules.newBuilder()
                            .setBytes(BytesRules.newBuilder().setMinLen(3))
                            .build()))
            .build();
    Descriptor descriptor =
        FileDescriptor.buildFrom(
                FileDescriptorProto.newBuilder()
                    .setName("blob.proto")
                    .setSyntax("proto3")
                    .addDependency(ValidateProto.getDescriptor().getName())
                    .addMessageType(DescriptorProto.newBuilder().setName("Blob").addField(data))
                    .build(),
                new FileDescriptor[] {ValidateProto.getDescriptor()})
            .findMessageTypeByName("Blob");
    Validator validator =
        ValidatorFactory.newBuilder()
            .withConfig(Config.newBuilder().setEnableNativeRules(nativeRules).build())
            .build();

    ValidationResult result =
        validator.validate(new OneField(descriptor.findFieldByName("data"), new byte[] {1}));

    assertThat(result.getViolations())
        .extracting(violation -> violation.toProto().getRuleId())
        .containsExactly("bytes.min_len");
  }

  private static Object convert(FieldDescriptor field, Object value) {
    Message message = ValidateMessageConverter.toMessage(new OneField(field, value));
    return message.getField(field);
  }

  private static FieldDescriptor field(Descriptor descriptor, String name) {
    return descriptor.findFieldByName(name);
  }

  /** A {@link ValidateMessage} with one populated field. */
  private static final class OneField implements ValidateMessage {
    private final FieldDescriptor field;
    private final Object value;

    OneField(FieldDescriptor field, Object value) {
      this.field = field;
      this.value = value;
    }

    @Override
    public Descriptor getDescriptorForType() {
      return field.getContainingType();
    }

    @Override
    public boolean hasField(FieldDescriptor other) {
      return other.equals(field);
    }

    @Override
    public @Nullable Object getField(FieldDescriptor other) {
      return other.equals(field) ? value : null;
    }
  }
}
