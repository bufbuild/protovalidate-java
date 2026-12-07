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

import build.buf.validate.DurationRules;
import build.buf.validate.TimestampRules;
import com.google.protobuf.BoolValue;
import com.google.protobuf.ByteString;
import com.google.protobuf.BytesValue;
import com.google.protobuf.DescriptorProtos.DescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldOptions;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.DoubleValue;
import com.google.protobuf.FloatValue;
import com.google.protobuf.Int32Value;
import com.google.protobuf.Int64Value;
import com.google.protobuf.StringValue;
import com.google.protobuf.Struct;
import com.google.protobuf.UInt32Value;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

public class PlainValueTest {
  private static Stream<Arguments> wrongTypes() {
    return Stream.of(
        Arguments.of(field(Int32Value.getDescriptor(), "value"), 1L, "Integer"),
        Arguments.of(field(UInt32Value.getDescriptor(), "value"), 1L, "Integer"),
        Arguments.of(field(Int64Value.getDescriptor(), "value"), 1, "Long"),
        Arguments.of(field(FloatValue.getDescriptor(), "value"), 1.0d, "Float"),
        Arguments.of(field(DoubleValue.getDescriptor(), "value"), 1.0f, "Double"),
        Arguments.of(field(BoolValue.getDescriptor(), "value"), "true", "Boolean"),
        Arguments.of(field(StringValue.getDescriptor(), "value"), 1, "String"),
        Arguments.of(field(BytesValue.getDescriptor(), "value"), new byte[] {1}, "ByteString"),
        Arguments.of(field(FieldDescriptorProto.getDescriptor(), "type"), "TYPE_INT32", "Integer"),
        Arguments.of(
            field(FieldDescriptorProto.getDescriptor(), "options"),
            FieldOptions.getDefaultInstance(),
            "ValidateMessage"),
        Arguments.of(
            field(TimestampRules.getDescriptor(), "const"),
            Duration.ofSeconds(1),
            "ValidateMessage"),
        Arguments.of(
            field(DurationRules.getDescriptor(), "const"),
            Instant.ofEpochSecond(1),
            "ValidateMessage"),
        Arguments.of(
            field(DescriptorProto.getDescriptor(), "field"), Collections.emptySet(), "List"),
        // protobuf-java returns map fields as a list of entries; the plain API wants a Map.
        Arguments.of(field(Struct.getDescriptor(), "fields"), Collections.emptyList(), "Map"));
  }

  @ParameterizedTest(name = "{0} = {1}")
  @MethodSource("wrongTypes")
  public void rejectsWrongType(FieldDescriptor field, Object value, String expected) {
    assertThatThrownBy(() -> new PlainValue(field, value, false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining(field.getFullName())
        .hasMessageContaining("must be of type " + expected)
        .hasMessageContaining(value.getClass().getName());
  }

  // Value.messageValue() promises null for collections, and the two implementations must agree.
  @Test
  public void messageValueIsNullForCollections() {
    FieldDescriptor repeated = field(DescriptorProto.getDescriptor(), "field");
    FieldDescriptor map = field(Struct.getDescriptor(), "fields");
    DescriptorProto withField =
        DescriptorProto.newBuilder().addField(FieldDescriptorProto.getDefaultInstance()).build();
    Struct withEntry =
        Struct.newBuilder().putFields("k", com.google.protobuf.Value.getDefaultInstance()).build();

    assertThat(new ObjectValue(repeated, withField.getField(repeated)).messageValue()).isNull();
    assertThat(new ObjectValue(map, withEntry.getField(map)).messageValue()).isNull();
    assertThat(new PlainValue(repeated, Collections.emptyList(), false).messageValue()).isNull();
    assertThat(new PlainValue(map, Collections.emptyMap(), false).messageValue()).isNull();
    assertThat(
            new ObjectValue(
                    field(FieldDescriptorProto.getDescriptor(), "options"),
                    FieldOptions.getDefaultInstance())
                .messageValue())
        .isNotNull();
  }

  @Test
  public void rejectsWrongElementType() {
    FieldDescriptor field = field(DescriptorProto.getDescriptor(), "reserved_name");
    assertThatThrownBy(() -> new PlainValue(field, Collections.singletonList(1), false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("must be of type String");
  }

  @Test
  public void acceptsDocumentedTypes() {
    FieldDescriptor enumField = field(FieldDescriptorProto.getDescriptor(), "type");
    Object number = FieldDescriptorProto.Type.TYPE_INT32.getNumber();
    Object descriptor = FieldDescriptorProto.Type.TYPE_INT32.getValueDescriptor();

    assertThat(new PlainValue(enumField, number, false).rawValue()).isEqualTo(number);
    assertThat(new PlainValue(enumField, descriptor, false).rawValue()).isEqualTo(number);
    assertThat(new PlainValue(enumField, null, false).rawValue()).isEqualTo(1);
    assertThat(
            new PlainValue(field(BytesValue.getDescriptor(), "value"), ByteString.EMPTY, false)
                .rawValue())
        .isEqualTo(ByteString.EMPTY);
  }

  private static FieldDescriptor field(Descriptor descriptor, String name) {
    return descriptor.findFieldByName(name);
  }
}
