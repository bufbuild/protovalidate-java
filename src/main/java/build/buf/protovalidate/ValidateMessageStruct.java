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

import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Message;
import dev.cel.common.types.CelType;
import dev.cel.common.types.StructTypeReference;
import dev.cel.common.values.NullValue;
import dev.cel.common.values.StructValue;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Presents a {@link ValidateMessage} to CEL as a struct. CEL reads fields with {@link #select},
 * which returns the default for unset fields, and evaluates {@code has()} with {@link #find}.
 */
// Messages are only read during validation, so the struct is effectively immutable.
@SuppressWarnings("Immutable")
final class ValidateMessageStruct extends StructValue<String, ValidateMessageStruct> {
  private final ValidateMessage message;
  private final Descriptor descriptor;
  // A rule may read the same field many times, for example a list inside a comprehension, and
  // each read would otherwise check and convert the whole value again.
  private final Map<String, Object> selected = new HashMap<>();

  ValidateMessageStruct(ValidateMessage message) {
    this.message = message;
    this.descriptor = message.getDescriptorForType();
  }

  // CEL unwraps a struct to value() when it ends a select chain. Returning the struct keeps the
  // message readable and comparable by contents after that, as protobuf-java messages are.
  @Override
  public ValidateMessageStruct value() {
    return this;
  }

  @Override
  public boolean isZeroValue() {
    return message.isEmpty();
  }

  @Override
  public CelType celType() {
    return StructTypeReference.create(descriptor.getFullName());
  }

  @Override
  public Object select(String fieldName) {
    Object value = selected.get(fieldName);
    if (value == null) {
      value = read(fieldName);
      selected.put(fieldName, value);
    }
    return value;
  }

  private Object read(String fieldName) {
    FieldDescriptor field = ValidateMessages.requiredField(descriptor, fieldName);
    // CEL reads an unset wrapper field as null, not as the wrapped default.
    if (!field.isRepeated()
        && field.getJavaType() == FieldDescriptor.JavaType.MESSAGE
        && ValidateMessages.isWrapper(field.getMessageType())
        && !message.hasField(field)) {
      return NullValue.NULL_VALUE;
    }
    return ValidateMessages.field(message, field).celValue();
  }

  @Override
  public Optional<Object> find(String fieldName) {
    FieldDescriptor field = ValidateMessages.requiredField(descriptor, fieldName);
    return message.hasField(field) ? Optional.of(select(fieldName)) : Optional.empty();
  }

  @Override
  public boolean equals(@Nullable Object other) {
    ValidateMessage that = asMessage(other);
    return that != null && contentEquals(message, that);
  }

  @Override
  public int hashCode() {
    int hash = descriptor.getFullName().hashCode();
    for (FieldDescriptor field : descriptor.getFields()) {
      if (message.hasField(field)) {
        hash = 31 * hash + field.getNumber();
      }
    }
    return hash;
  }

  // CEL message literals and nested protobuf-java values compare equal to structs with the same
  // contents.
  private static @Nullable ValidateMessage asMessage(@Nullable Object value) {
    if (value instanceof ValidateMessageStruct) {
      return ((ValidateMessageStruct) value).message;
    }
    if (value instanceof Message) {
      return new ProtobufValidateMessage((Message) value);
    }
    return null;
  }

  // Compares getField's plain values rather than CEL values, so types that CEL converts, such as
  // wrappers and Timestamps, need no special cases.
  private static boolean contentEquals(ValidateMessage left, ValidateMessage right) {
    Descriptor leftType = left.getDescriptorForType();
    Descriptor rightType = right.getDescriptorForType();
    if (!leftType.getFullName().equals(rightType.getFullName())
        || leftType.getFields().size() != rightType.getFields().size()) {
      return false;
    }
    for (FieldDescriptor leftField : leftType.getFields()) {
      // The messages may use different descriptor instances for the same type, and protobuf-java
      // rejects a FieldDescriptor from another instance.
      FieldDescriptor rightField = rightType.findFieldByNumber(leftField.getNumber());
      if (rightField == null) {
        return false;
      }
      boolean present = left.hasField(leftField);
      if (present != right.hasField(rightField)) {
        return false;
      }
      if (present && !plainEquals(plainField(left, leftField), plainField(right, rightField))) {
        return false;
      }
    }
    return true;
  }

  // Other runtimes' values are type-checked, as they are when a rule reads the field.
  private static @Nullable Object plainField(ValidateMessage message, FieldDescriptor field) {
    return message instanceof ProtobufValidateMessage
        ? message.getField(field)
        : ValidateMessages.field(message, field).rawValue();
  }

  private static boolean plainEquals(@Nullable Object left, @Nullable Object right) {
    left = enumNumber(left);
    right = enumNumber(right);
    if (left instanceof ValidateMessage && right instanceof ValidateMessage) {
      return contentEquals((ValidateMessage) left, (ValidateMessage) right);
    }
    if (left instanceof List && right instanceof List) {
      List<?> leftList = (List<?>) left;
      List<?> rightList = (List<?>) right;
      if (leftList.size() != rightList.size()) {
        return false;
      }
      for (int i = 0; i < leftList.size(); i++) {
        if (!plainEquals(leftList.get(i), rightList.get(i))) {
          return false;
        }
      }
      return true;
    }
    if (left instanceof Map && right instanceof Map) {
      Map<?, ?> leftMap = (Map<?, ?>) left;
      Map<?, ?> rightMap = (Map<?, ?>) right;
      if (leftMap.size() != rightMap.size()) {
        return false;
      }
      for (Map.Entry<?, ?> entry : leftMap.entrySet()) {
        if (!rightMap.containsKey(entry.getKey())
            || !plainEquals(entry.getValue(), rightMap.get(entry.getKey()))) {
          return false;
        }
      }
      return true;
    }
    return Objects.equals(left, right);
  }

  private static @Nullable Object enumNumber(@Nullable Object value) {
    return value instanceof EnumValueDescriptor ? ((EnumValueDescriptor) value).getNumber() : value;
  }
}
