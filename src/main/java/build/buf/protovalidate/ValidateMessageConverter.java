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

import com.google.protobuf.ByteString;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.Message;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Converts a {@link ValidateMessage} to a protobuf-java {@link DynamicMessage}. */
final class ValidateMessageConverter {
  private ValidateMessageConverter() {}

  static Message toMessage(ValidateMessage message) {
    Descriptor descriptor = message.getDescriptorForType();
    DynamicMessage.Builder builder = DynamicMessage.newBuilder(descriptor);
    for (FieldDescriptor field : descriptor.getFields()) {
      if (!message.hasField(field)) {
        continue;
      }
      Object value = message.getField(field);
      if (value == null) {
        continue;
      }
      try {
        setField(builder, field, value);
      } catch (IllegalArgumentException | ClassCastException e) {
        throw new IllegalArgumentException(
            "field \"" + field.getFullName() + "\" has an invalid value: " + e.getMessage(), e);
      }
    }
    return builder.setUnknownFields(message.getUnknownFields()).build();
  }

  private static void setField(
      DynamicMessage.Builder builder, FieldDescriptor field, Object value) {
    if (field.isMapField()) {
      Descriptor entryType = field.getMessageType();
      FieldDescriptor keyField = entryType.findFieldByNumber(1);
      FieldDescriptor valueField = entryType.findFieldByNumber(2);
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
        builder.addRepeatedField(
            field,
            DynamicMessage.newBuilder(entryType)
                .setField(keyField, toProto(keyField, entry.getKey()))
                .setField(valueField, toProto(valueField, entry.getValue()))
                .build());
      }
    } else if (field.isRepeated()) {
      for (Object element : (List<?>) value) {
        builder.addRepeatedField(field, toProto(field, element));
      }
    } else {
      builder.setField(field, toProto(field, value));
    }
  }

  private static Object toProto(FieldDescriptor field, @Nullable Object value) {
    if (value == null) {
      throw new IllegalArgumentException("list elements and map keys and values must not be null");
    }
    switch (field.getJavaType()) {
      case BYTE_STRING:
        // DynamicMessage stores a byte[] as is, but native rules read bytes as ByteString.
        return value instanceof byte[] ? ByteString.copyFrom((byte[]) value) : value;
      case ENUM:
        return value instanceof EnumValueDescriptor
            ? value
            : field.getEnumType().findValueByNumberCreatingIfUnknown((Integer) value);
      case MESSAGE:
        return toMessage((ValidateMessage) value);
      default:
        return value;
    }
  }
}
