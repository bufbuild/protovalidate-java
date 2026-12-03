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

import build.buf.protovalidate.exceptions.CompilationException;
import build.buf.protovalidate.exceptions.ExecutionException;
import build.buf.protovalidate.exceptions.ValidationException;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Message;
import java.util.ArrayList;
import java.util.List;

final class ValidatorImpl implements Validator {
  /** evaluatorBuilder is the builder used to construct the evaluator for a given message. */
  private final EvaluatorBuilder evaluatorBuilder;

  /**
   * failFast indicates whether the validator should stop evaluating rules after the first
   * violation.
   */
  private final boolean failFast;

  ValidatorImpl(Config config) {
    this.evaluatorBuilder = new EvaluatorBuilder(ValidateLibrary.newCel(), config);
    this.failFast = config.isFailFast();
  }

  ValidatorImpl(Config config, List<Descriptor> descriptors, boolean disableLazy)
      throws CompilationException {
    this.evaluatorBuilder =
        new EvaluatorBuilder(ValidateLibrary.newCel(), config, descriptors, disableLazy);
    this.failFast = config.isFailFast();
  }

  @Override
  public ValidationResult validate(Message msg) throws ValidationException {
    if (msg == null) {
      return ValidationResult.EMPTY;
    }
    return validate(new ProtobufValidateMessage(msg));
  }

  @Override
  public ValidationResult validate(ValidateMessage message) throws ValidationException {
    if (message == null) {
      return ValidationResult.EMPTY;
    }
    Evaluator evaluator = evaluatorBuilder.load(message.getDescriptorForType());
    List<RuleViolation.Builder> result;
    try {
      result = evaluator.evaluate(new ValidateMessageValue(message), this.failFast);
    } catch (IllegalArgumentException e) {
      // A CEL rule that reads a field of the wrong type already reports it as an
      // ExecutionException, so a native rule that reads it first does the same.
      if (message instanceof ProtobufValidateMessage) {
        throw e;
      }
      ExecutionException wrapped = new ExecutionException(String.valueOf(e.getMessage()));
      wrapped.initCause(e);
      throw wrapped;
    }
    if (result.isEmpty()) {
      return ValidationResult.EMPTY;
    }
    List<Violation> violations = new ArrayList<>(result.size());
    for (RuleViolation.Builder builder : result) {
      violations.add(builder.build());
    }
    return new ValidationResult(violations);
  }
}
