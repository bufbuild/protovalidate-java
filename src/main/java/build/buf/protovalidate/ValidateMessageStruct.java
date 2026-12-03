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
    ValidateMessageStruct that = asStruct(other);
    if (that == null
        || !descriptor.getFullName().equals(that.descriptor.getFullName())
        || descriptor.getFields().size() != that.descriptor.getFields().size()) {
      return false;
    }
    for (FieldDescriptor field : descriptor.getFields()) {
      // The other message may use a different descriptor instance for the same type, and
      // protobuf-java rejects a FieldDescriptor from another instance.
      FieldDescriptor thatField = that.descriptor.findFieldByNumber(field.getNumber());
      if (thatField == null) {
        return false;
      }
      boolean present = message.hasField(field);
      if (present != that.message.hasField(thatField)) {
        return false;
      }
      if (present && !celEquals(select(field.getName()), that.select(thatField.getName()))) {
        return false;
      }
    }
    return true;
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

  // A protobuf-java message is compared field by field, so CEL message literals and nested
  // protobuf-java values compare equal to structs with the same contents.
  private static @Nullable ValidateMessageStruct asStruct(@Nullable Object value) {
    if (value instanceof ValidateMessageStruct) {
      return (ValidateMessageStruct) value;
    }
    if (value instanceof Message) {
      return new ValidateMessageStruct(new ProtobufValidateMessage((Message) value));
    }
    return null;
  }

  // A ValidateMessage's wrapper, Timestamp and Duration fields read as CEL values, but a
  // protobuf-java message's read as messages unless they use the generated classes.
  private static Object unwrap(Object value) {
    if (!(value instanceof Message)) {
      return value;
    }
    Message message = (Message) value;
    if (ValidateMessages.isWrapper(message.getDescriptorForType())) {
      FieldDescriptor field = message.getDescriptorForType().findFieldByName("value");
      return ProtoAdapter.scalarToCel(field.getType(), message.getField(field));
    }
    Object time = ValidateMessages.time(new ProtobufValidateMessage(message));
    return time != null ? time : value;
  }

  private static boolean celEquals(Object left, Object right) {
    left = unwrap(left);
    right = unwrap(right);
    ValidateMessageStruct struct = asStruct(left);
    if (struct != null) {
      return struct.equals(right);
    }
    if (left instanceof List && right instanceof List) {
      List<?> leftList = (List<?>) left;
      List<?> rightList = (List<?>) right;
      if (leftList.size() != rightList.size()) {
        return false;
      }
      for (int i = 0; i < leftList.size(); i++) {
        if (!celEquals(leftList.get(i), rightList.get(i))) {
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
            || !celEquals(entry.getValue(), rightMap.get(entry.getKey()))) {
          return false;
        }
      }
      return true;
    }
    return Objects.equals(left, right);
  }
}
