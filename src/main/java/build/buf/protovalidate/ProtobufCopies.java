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

import com.google.protobuf.Any;
import com.google.protobuf.CodedInputStream;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.ListValue;
import com.google.protobuf.Message;
import com.google.protobuf.Parser;
import com.google.protobuf.Struct;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

// CEL unpacks Any and reads Struct, Value and ListValue as JSON values, but only for
// protobuf-java messages, so ValidateMessages of these types are copied into them.
final class ProtobufCopies {
  private static final Map<String, Parser<? extends Message>> PARSERS = new HashMap<>();

  static {
    PARSERS.put("google.protobuf.Any", Any.parser());
    PARSERS.put("google.protobuf.Struct", Struct.parser());
    PARSERS.put("google.protobuf.Value", com.google.protobuf.Value.parser());
    PARSERS.put("google.protobuf.ListValue", ListValue.parser());
  }

  private ProtobufCopies() {}

  static @Nullable Message copyIfSpecial(ValidateMessage message) {
    Parser<? extends Message> parser = PARSERS.get(message.getDescriptorForType().getFullName());
    if (parser == null) {
      return null;
    }
    // The message's descriptor may not be the generated class's, so copy through the wire form.
    // protobuf-java has no depth limit for messages built in memory, so neither does the copy.
    CodedInputStream input = copy(message).toByteString().newCodedInput();
    input.setRecursionLimit(Integer.MAX_VALUE);
    try {
      return parser.parseFrom(input);
    } catch (InvalidProtocolBufferException e) {
      throw new IllegalArgumentException(
          "can't copy " + message.getDescriptorForType().getFullName() + ": " + e.getMessage(), e);
    }
  }

  private static DynamicMessage copy(ValidateMessage message) {
    Descriptor descriptor = message.getDescriptorForType();
    DynamicMessage.Builder builder = DynamicMessage.newBuilder(descriptor);
    for (FieldDescriptor field : descriptor.getFields()) {
      if (!message.hasField(field)) {
        continue;
      }
      Value value = ValidateMessages.field(message, field);
      if (field.isMapField()) {
        Descriptor entryType = field.getMessageType();
        FieldDescriptor keyField = entryType.findFieldByNumber(1);
        FieldDescriptor valueField = entryType.findFieldByNumber(2);
        for (Map.Entry<Value, Value> entry : value.mapValue().entrySet()) {
          builder.addRepeatedField(
              field,
              DynamicMessage.newBuilder(entryType)
                  .setField(keyField, entry.getKey().rawValue())
                  .setField(valueField, element(valueField, entry.getValue()))
                  .build());
        }
      } else if (field.isRepeated()) {
        for (Value element : value.repeatedValue()) {
          builder.addRepeatedField(field, element(field, element));
        }
      } else {
        builder.setField(field, element(field, value));
      }
    }
    return builder.build();
  }

  private static Object element(FieldDescriptor field, Value value) {
    switch (field.getJavaType()) {
      case MESSAGE:
        ValidateMessage message = value.messageValue();
        return message == null
            ? DynamicMessage.getDefaultInstance(field.getMessageType())
            : copy(message);
      case ENUM:
        Object number = value.rawValue();
        return number instanceof EnumValueDescriptor
            ? number
            : field.getEnumType().findValueByNumberCreatingIfUnknown((Integer) number);
      default:
        return value.rawValue();
    }
  }
}
