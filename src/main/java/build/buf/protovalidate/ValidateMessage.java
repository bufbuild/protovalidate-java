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
import com.google.protobuf.UnknownFieldSet;
import org.jspecify.annotations.Nullable;

/**
 * {@link ValidateMessage} gives protovalidate-java read access to a message from another protobuf
 * runtime, so that {@link Validator#validate(ValidateMessage)} can validate it.
 */
public interface ValidateMessage {
  /**
   * The {@link Descriptor} of the message's type.
   *
   * @return The descriptor.
   */
  Descriptor getDescriptorForType();

  /**
   * Whether the field is populated. Repeated and map fields are populated when non-empty. Fields
   * with explicit presence are populated when set, including a set default value. Other scalar
   * fields are populated when their value differs from the protobuf default.
   *
   * @param field The field descriptor to check for.
   * @return Whether the field is present.
   */
  boolean hasField(FieldDescriptor field);

  /**
   * Returns the plain Java value of a populated field. The validator only calls this for fields
   * where {@link #hasField} returns true.
   *
   * <p>Singular values use these types. Unsigned integers use the signed type with the same bits.
   *
   * <ul>
   *   <li>int32, sint32, sfixed32, uint32, fixed32: {@link Integer}
   *   <li>int64, sint64, sfixed64, uint64, fixed64: {@link Long}
   *   <li>float: {@link Float}; double: {@link Double}; bool: {@link Boolean}
   *   <li>string: {@link String}; bytes: {@link com.google.protobuf.ByteString} or {@code byte[]}
   *   <li>enum: the number as an {@link Integer}
   *   <li>message: a {@link ValidateMessage}
   * </ul>
   *
   * <p>Repeated fields are a {@link java.util.List} of those values, and map fields a {@link
   * java.util.Map}. If a value has a different type, validation throws {@link
   * IllegalArgumentException} naming the field.
   *
   * @param field The field descriptor for which to retrieve a value.
   * @return The field's value.
   */
  @Nullable Object getField(FieldDescriptor field);

  /**
   * The message's unknown fields. They only affect validation by making an otherwise empty message
   * non-empty, which matters for rules that ignore empty messages.
   *
   * @return The unknown fields; empty by default.
   */
  default UnknownFieldSet getUnknownFields() {
    return UnknownFieldSet.getDefaultInstance();
  }
}
