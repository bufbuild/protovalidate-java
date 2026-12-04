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

import com.google.protobuf.Descriptors;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * {@link Value} is a wrapper around a protobuf value that provides helper methods for accessing the
 * value.
 *
 * <p>Field values and collection elements use the following representations. Unsigned raw integers
 * use the signed Java type with the same bit pattern. Enum numbers must fit in a signed 32-bit
 * integer.
 *
 * <table>
 * <caption>Value representations by protobuf type</caption>
 * <tr><th>Protobuf type</th><th>{@code rawValue()}</th><th>{@code jvmValue(Object.class)}</th></tr>
 * <tr><td>32-bit signed integers</td><td>{@link Integer}</td><td>{@link Integer} or {@link Long}</td></tr>
 * <tr><td>64-bit signed integers</td><td>{@link Long}</td><td>{@link Long}</td></tr>
 * <tr><td>32-bit unsigned integers</td><td>{@link Integer}</td><td>{@link com.google.common.primitives.UnsignedLong}</td></tr>
 * <tr><td>64-bit unsigned integers</td><td>{@link Long}</td><td>{@link com.google.common.primitives.UnsignedLong}</td></tr>
 * <tr><td>float</td><td>{@link Float}</td><td>{@link Double}</td></tr>
 * <tr><td>double</td><td>{@link Double}</td><td>{@link Double}</td></tr>
 * <tr><td>bool</td><td>{@link Boolean}</td><td>{@link Boolean}</td></tr>
 * <tr><td>string</td><td>{@link String}</td><td>{@link String}</td></tr>
 * <tr><td>bytes</td><td>{@link com.google.protobuf.ByteString}</td><td>{@link dev.cel.common.values.CelByteString}</td></tr>
 * <tr><td>enum</td><td>{@link Descriptors.EnumValueDescriptor}, {@link Integer}, or {@link Long}</td><td>{@link Integer} or {@link Long}</td></tr>
 * <tr><td>message or group</td><td>The runtime's message object</td><td>The runtime's message object or its adapted representation</td></tr>
 * <tr><td>repeated</td><td>{@link List} of raw elements</td><td>{@link List} of JVM elements</td></tr>
 * <tr><td>map</td><td>{@link Map} of raw keys and values, or a {@link List} of protobuf-java entry messages</td><td>{@link Map} of JVM keys and values</td></tr>
 * </table>
 *
 * <p>Message validation and emptiness checks use {@link #messageValue()}, so message objects need
 * not implement protobuf-java's {@code Message} or compare equal across runtimes. The
 * representation returned by {@link #celValue()} must independently satisfy CEL's type
 * requirements.
 */
public interface Value {
  /**
   * Get the field descriptor that corresponds to the underlying Value, if it is a message field.
   *
   * @return The underlying {@link Descriptors.FieldDescriptor}. null if the underlying value is not
   *     a message field.
   */
  Descriptors.@Nullable FieldDescriptor fieldDescriptor();

  /**
   * Get the underlying value as a {@link ValidateMessage} type.
   *
   * @return A non-null view for a singular message or message element; null for scalar and
   *     collection values.
   */
  @Nullable ValidateMessage messageValue();

  /**
   * Returns the raw representation specified in the {@link Value} type table for native rules.
   *
   * @return The non-null raw value.
   */
  Object rawValue();

  /**
   * Get the underlying value as a list.
   *
   * @return The underlying value as a list. Empty list is returned if the underlying type is not a
   *     list.
   */
  List<Value> repeatedValue();

  /**
   * Get the underlying value as a map.
   *
   * @return The underlying value as a map. Empty map is returned if the underlying type is not a
   *     map.
   */
  Map<Value, Value> mapValue();

  /**
   * Get the underlying value as it should be provided to CEL.
   *
   * @return The underlying value as a CEL-compatible type.
   */
  Object celValue();

  /**
   * Returns the JVM representation specified in the {@link Value} type table, cast to {@code
   * clazz}.
   *
   * <p>Values returned by {@link ValidateMessage#getField}, {@link #repeatedValue}, or {@link
   * #mapValue} must support {@code Object.class} for violation details, including message-valued
   * fields and elements. Scalars must also support their compatible Java supertypes: numeric values
   * accept {@code Number.class}, booleans accept {@code Boolean.class}, and strings accept {@code
   * String.class}. Scalar zero-value checks use this representation.
   *
   * @param clazz The inferred class.
   * @return The value cast to the inferred class type.
   * @param <T> The class type.
   */
  <T> T jvmValue(Class<T> clazz);
}
