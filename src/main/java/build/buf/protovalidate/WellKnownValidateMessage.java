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
import com.google.protobuf.Descriptors.FieldDescriptor;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A well-known-type message built from the Java value that {@link ValidateMessage#getField} may
 * return in its place. Every field of these types has implicit presence.
 */
final class WellKnownValidateMessage implements ValidateMessage {
  private static final int NANOS_PER_SECOND = 1_000_000_000;

  private final Descriptor descriptor;
  private final Map<FieldDescriptor, Object> fields;
  private final @Nullable Object time;

  private WellKnownValidateMessage(
      Descriptor descriptor, Map<FieldDescriptor, Object> fields, @Nullable Object time) {
    this.descriptor = descriptor;
    this.fields = fields;
    this.time = time;
  }

  static WellKnownValidateMessage wrapper(
      Descriptor descriptor, FieldDescriptor valueField, Object value) {
    Map<FieldDescriptor, Object> fields = new HashMap<>();
    fields.put(valueField, value);
    return new WellKnownValidateMessage(descriptor, fields, null);
  }

  static WellKnownValidateMessage timestamp(Descriptor descriptor, Instant instant) {
    return secondsAndNanos(descriptor, instant.getEpochSecond(), instant.getNano(), instant);
  }

  static WellKnownValidateMessage duration(Descriptor descriptor, Duration duration) {
    long seconds = duration.getSeconds();
    int nanos = duration.getNano();
    // java.time.Duration keeps nanos non-negative, but protobuf gives seconds and nanos the same
    // sign, so -1.5s is -1s and -500000000ns rather than -2s and 500000000ns.
    if (seconds < 0 && nanos > 0) {
      seconds += 1;
      nanos -= NANOS_PER_SECOND;
    }
    return secondsAndNanos(descriptor, seconds, nanos, duration);
  }

  private static WellKnownValidateMessage secondsAndNanos(
      Descriptor descriptor, long seconds, int nanos, Object time) {
    Map<FieldDescriptor, Object> fields = new HashMap<>();
    fields.put(ValidateMessages.requiredField(descriptor, "seconds"), seconds);
    fields.put(ValidateMessages.requiredField(descriptor, "nanos"), nanos);
    return new WellKnownValidateMessage(descriptor, fields, time);
  }

  /** The {@link Instant} or {@link Duration} this message was built from, or null. */
  @Nullable Object time() {
    return time;
  }

  @Override
  public Descriptor getDescriptorForType() {
    return descriptor;
  }

  @Override
  public boolean hasField(FieldDescriptor field) {
    Object value = fields.get(field);
    if (value == null) {
      return false;
    }
    // Matches protobuf-java, which treats -0.0 as set.
    if (value instanceof Float) {
      return Float.floatToRawIntBits((Float) value) != 0;
    }
    if (value instanceof Double) {
      return Double.doubleToRawLongBits((Double) value) != 0;
    }
    if (value instanceof Number) {
      return ((Number) value).longValue() != 0;
    }
    if (value instanceof Boolean) {
      return (Boolean) value;
    }
    if (value instanceof String) {
      return !((String) value).isEmpty();
    }
    if (value instanceof ByteString) {
      return !((ByteString) value).isEmpty();
    }
    return true;
  }

  @Override
  public @Nullable Object getField(FieldDescriptor field) {
    return fields.get(field);
  }
}
