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
import dev.cel.common.types.CelType;
import dev.cel.common.types.StructTypeReference;
import dev.cel.common.values.NullValue;
import dev.cel.common.values.StructValue;
import java.util.Optional;

/**
 * Presents a {@link ValidateMessage} to CEL as a struct. CEL reads fields with {@link #select},
 * which returns the default for unset fields, and evaluates {@code has()} with {@link #find}.
 */
// Messages are only read during validation, so the struct is effectively immutable.
@SuppressWarnings("Immutable")
final class ValidateMessageStruct extends StructValue<String, ValidateMessage> {
  private final ValidateMessage message;
  private final Descriptor descriptor;

  ValidateMessageStruct(ValidateMessage message) {
    this.message = message;
    this.descriptor = message.getDescriptorForType();
  }

  @Override
  public ValidateMessage value() {
    return message;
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
}
