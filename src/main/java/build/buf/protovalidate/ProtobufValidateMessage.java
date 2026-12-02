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
import com.google.protobuf.Descriptors.OneofDescriptor;
import com.google.protobuf.Message;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** {@link ValidateMessage} over a protobuf-java {@link Message}. */
final class ProtobufValidateMessage implements ValidateMessage {
  private final Message message;

  ProtobufValidateMessage(Message message) {
    this.message = message;
  }

  Message getMessage() {
    return message;
  }

  /** The validator reads protobuf-java fields through this, skipping the plain conversion. */
  Value fieldValue(FieldDescriptor field) {
    return new ObjectValue(field, message.getField(field));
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
  public @Nullable Object getField(FieldDescriptor field) {
    if (!field.isRepeated() && field.hasPresence() && !message.hasField(field)) {
      return null;
    }
    Object value = message.getField(field);
    if (field.isMapField()) {
      FieldDescriptor keyField = field.getMessageType().findFieldByNumber(1);
      FieldDescriptor valueField = field.getMessageType().findFieldByNumber(2);
      Map<Object, Object> out = new LinkedHashMap<>();
      for (Object entry : (List<?>) value) {
        Message entryMessage = (Message) entry;
        out.put(
            plain(keyField, entryMessage.getField(keyField)),
            plain(valueField, entryMessage.getField(valueField)));
      }
      return out;
    }
    if (field.isRepeated()) {
      List<Object> out = new ArrayList<>();
      for (Object element : (List<?>) value) {
        out.add(plain(field, element));
      }
      return out;
    }
    return plain(field, value);
  }

  private static Object plain(FieldDescriptor field, Object value) {
    if (value instanceof EnumValueDescriptor) {
      return ((EnumValueDescriptor) value).getNumber();
    }
    if (field.getJavaType() == FieldDescriptor.JavaType.MESSAGE) {
      return new ProtobufValidateMessage((Message) value);
    }
    return value;
  }
}
