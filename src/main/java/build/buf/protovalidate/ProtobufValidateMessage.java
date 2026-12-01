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
import com.google.protobuf.Message;
import org.jspecify.annotations.Nullable;

class ProtobufValidateMessage implements ValidateMessage {
  private final Message message;

  ProtobufValidateMessage(Message message) {
    this.message = message;
  }

  public Message getMessage() {
    return message;
  }

  @Override
  public Descriptor getDescriptorForType() {
    return message.getDescriptorForType();
  }

  @Override
  public boolean hasField(FieldDescriptor field) {
    return field.isRepeated() ? message.getRepeatedFieldCount(field) > 0 : message.hasField(field);
  }

  @Override
  public @Nullable FieldDescriptor getOneofFieldDescriptor(OneofDescriptor oneof) {
    return message.getOneofFieldDescriptor(oneof);
  }

  @Override
  public boolean isEmpty() {
    return message.equals(message.getDefaultInstanceForType());
  }

  @Override
  public Value getField(FieldDescriptor field) {
    return new ObjectValue(field, message.getField(field));
  }

  @Override
  public Object celValue() {
    return message;
  }
}
