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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The {@link Value} type that contains a {@link ValidateMessage}. */
final class MessageValue implements Value {

  private final ValidateMessage value;

  /**
   * Constructs a {@link MessageValue} with the provided message value.
   *
   * @param value The message value.
   */
  MessageValue(ValidateMessage value) {
    this.value = value;
  }

  @Override
  public Descriptors.@Nullable FieldDescriptor fieldDescriptor() {
    return null;
  }

  @Override
  public ValidateMessage messageValue() {
    return value;
  }

  @Override
  public Object celValue() {
    return ValidateMessages.cel(value);
  }

  @Override
  public <T> T value(Class<T> clazz) {
    throw new UnsupportedOperationException(
        "value(Class) returns a scalar for native rule evaluation and is not supported on a message"
            + " value; use messageValue() or celValue() instead");
  }

  @Override
  public Object rawValue() {
    return value;
  }

  @Override
  public List<Value> repeatedValue() {
    return Collections.emptyList();
  }

  @Override
  public Map<Value, Value> mapValue() {
    return Collections.emptyMap();
  }
}
