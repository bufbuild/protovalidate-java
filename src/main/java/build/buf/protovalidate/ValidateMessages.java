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
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Reads {@link ValidateMessage} fields as validator {@link Value}s and CEL values. */
final class ValidateMessages {
  private static final Set<String> WRAPPER_TYPES =
      new HashSet<>(
          Arrays.asList(
              "google.protobuf.DoubleValue",
              "google.protobuf.FloatValue",
              "google.protobuf.Int64Value",
              "google.protobuf.UInt64Value",
              "google.protobuf.Int32Value",
              "google.protobuf.UInt32Value",
              "google.protobuf.BoolValue",
              "google.protobuf.StringValue",
              "google.protobuf.BytesValue"));

  private ValidateMessages() {}

  static Value field(ValidateMessage message, FieldDescriptor field) {
    if (message instanceof ProtobufValidateMessage) {
      return ((ProtobufValidateMessage) message).fieldValue(field);
    }
    return new PlainValue(field, message.getField(field), false);
  }

  /** Returns what CEL sees for a message, using CEL's own types for well-known types. */
  static Object cel(ValidateMessage message) {
    if (message instanceof ProtobufValidateMessage) {
      return ((ProtobufValidateMessage) message).getMessage();
    }
    Object time = time(message);
    if (time != null) {
      return time;
    }
    Descriptor descriptor = message.getDescriptorForType();
    if (isWrapper(descriptor)) {
      return field(message, requiredField(descriptor, "value")).celValue();
    }
    Object copy = ProtobufCopies.copyIfSpecial(message);
    return copy != null ? copy : new ValidateMessageStruct(message);
  }

  /** Returns a Timestamp as an {@link Instant} and a Duration as a {@link Duration}, or null. */
  static @Nullable Object time(ValidateMessage message) {
    if (message instanceof WellKnownValidateMessage) {
      Object time = ((WellKnownValidateMessage) message).time();
      if (time != null) {
        return time;
      }
    }
    String name = message.getDescriptorForType().getFullName();
    try {
      if (name.equals("google.protobuf.Timestamp")) {
        return Instant.ofEpochSecond(longField(message, "seconds"), longField(message, "nanos"));
      }
      if (name.equals("google.protobuf.Duration")) {
        return Duration.ofSeconds(longField(message, "seconds"), longField(message, "nanos"));
      }
    } catch (DateTimeException | ArithmeticException e) {
      // The validator reports IllegalArgumentExceptions from other runtimes' values as
      // ExecutionExceptions.
      throw new IllegalArgumentException(name + " value is out of range: " + e.getMessage(), e);
    }
    return null;
  }

  static boolean isWrapper(Descriptor descriptor) {
    return WRAPPER_TYPES.contains(descriptor.getFullName());
  }

  static FieldDescriptor requiredField(Descriptor descriptor, String name) {
    FieldDescriptor field = descriptor.findFieldByName(name);
    if (field == null) {
      throw new IllegalArgumentException(
          "no field \"" + name + "\" in " + descriptor.getFullName());
    }
    return field;
  }

  private static long longField(ValidateMessage message, String name) {
    FieldDescriptor field = requiredField(message.getDescriptorForType(), name);
    return ((Number) field(message, field).rawValue()).longValue();
  }
}
