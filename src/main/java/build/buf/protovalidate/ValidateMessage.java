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
import com.google.protobuf.Descriptors.OneofDescriptor;
import org.jspecify.annotations.Nullable;

/**
 * {@link ValidateMessage} is a wrapper around a protobuf message that provides reflective access to
 * the underlying message.
 *
 * <p>{@link ValidateMessage} is a runtime-independent interface. Any protobuf runtime that
 * implements this interface can wrap its messages so that protovalidate-java can validate them.
 */
public interface ValidateMessage {
  /**
   * The {@link Descriptor} of the wrapped message's type.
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
   * Returns the populated member of a oneof, or null when no member is set.
   *
   * @param oneof The oneof to inspect.
   * @return The populated field descriptor, or null.
   */
  default @Nullable FieldDescriptor getOneofFieldDescriptor(OneofDescriptor oneof) {
    for (FieldDescriptor field : oneof.getFields()) {
      if (hasField(field)) {
        return field;
      }
    }
    return null;
  }

  /**
   * Whether the message has no populated fields. Implementations retaining extensions or unknown
   * fields must override this method to include them in the emptiness check.
   *
   * @return Whether the message is empty.
   */
  default boolean isEmpty() {
    for (FieldDescriptor field : getDescriptorForType().getFields()) {
      if (hasField(field)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Returns the plain Java value of a field, or null when the field is unset. The validator
   * substitutes the protobuf default for unset fields and does all conversion for CEL itself.
   *
   * <p>Singular values use these types. Unsigned integers use the signed type with the same bits.
   *
   * <ul>
   *   <li>int32, sint32, sfixed32, uint32, fixed32: {@link Integer}
   *   <li>int64, sint64, sfixed64, uint64, fixed64: {@link Long}
   *   <li>float: {@link Float}; double: {@link Double}; bool: {@link Boolean}
   *   <li>string: {@link String}
   *   <li>bytes: {@link com.google.protobuf.ByteString}, {@code byte[]} or {@link
   *       java.nio.ByteBuffer}. Arrays and buffers are read without copying, so they must not
   *       change while validation runs.
   *   <li>enum: the number as an {@link Integer}
   *   <li>message: a {@link ValidateMessage}
   * </ul>
   *
   * <p>Some well-known types also accept the Java value that runtimes commonly map them to:
   *
   * <ul>
   *   <li>google.protobuf.Timestamp: {@link java.time.Instant}
   *   <li>google.protobuf.Duration: {@link java.time.Duration}
   *   <li>wrapper types such as google.protobuf.Int32Value: the wrapped value, using the type for
   *       its {@code value} field above
   * </ul>
   *
   * <p>Repeated fields are a {@link java.util.List} of those values, and map fields a {@link
   * java.util.Map}. If a value has a different type, validation fails with an exception that names
   * the field.
   *
   * @param field The field descriptor for which to retrieve a value.
   * @return The field's value, or null when the field is unset.
   */
  @Nullable Object getField(FieldDescriptor field);
}
