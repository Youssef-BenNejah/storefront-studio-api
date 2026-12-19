package com.attia.advanced_auth_api.exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {
	@ExceptionHandler(ResponseStatusException.class)
	public ResponseEntity<ProblemDetail> handleResponseStatus(ResponseStatusException ex, HttpServletRequest request) {
		String detail = ex.getReason() == null ? ex.getMessage() : ex.getReason();
		int status = ex.getStatusCode().value();
		String code = ErrorCode.forStatus(status);
		Long retryAfter = null;
		List<FieldIssue> errors = null;
		Map<String, Object> extra = Map.of();
		if (ex instanceof ApiException api) {
			code = api.getCode();
			retryAfter = api.getRetryAfterSeconds();
			errors = api.getErrors();
			extra = api.getExtra();
		}
		return respond(ex.getStatusCode(), code, detail, request, errors, retryAfter, extra);
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ProblemDetail> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
		List<FieldIssue> errors = ex.getBindingResult().getFieldErrors().stream()
				.map(this::toIssue)
				.toList();
		String detail = errors.stream()
				.map(issue -> issue.field() + ": " + issue.message())
				.reduce((a, b) -> a + ", " + b)
				.orElse("Validation failed");
		return respond(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, detail, request, errors, null);
	}

	@ExceptionHandler(ConstraintViolationException.class)
	public ResponseEntity<ProblemDetail> handleConstraint(ConstraintViolationException ex, HttpServletRequest request) {
		List<FieldIssue> errors = ex.getConstraintViolations().stream()
				.map(v -> new FieldIssue(v.getPropertyPath().toString(), v.getMessage()))
				.toList();
		return respond(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "Validation failed", request, errors, null);
	}

	@ExceptionHandler({
			HttpMessageNotReadableException.class,
			MissingServletRequestParameterException.class,
			MethodArgumentTypeMismatchException.class })
	public ResponseEntity<ProblemDetail> handleBadRequest(Exception ex, HttpServletRequest request) {
		return respond(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Malformed request", request, null, null);
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	public ResponseEntity<ProblemDetail> handleTooLarge(MaxUploadSizeExceededException ex,
			HttpServletRequest request) {
		return respond(HttpStatus.PAYLOAD_TOO_LARGE, ErrorCode.PAYLOAD_TOO_LARGE, "The file is larger than 5 MB",
				request, null, null);
	}

	@ExceptionHandler(MissingServletRequestPartException.class)
	public ResponseEntity<ProblemDetail> handleMissingPart(MissingServletRequestPartException ex,
			HttpServletRequest request) {
		return respond(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "The " + ex.getRequestPartName()
				+ " part is required", request, List.of(new FieldIssue(ex.getRequestPartName(), "is required")), null);
	}

	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	public ResponseEntity<ProblemDetail> handleMediaType(HttpMediaTypeNotSupportedException ex,
			HttpServletRequest request) {
		return respond(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ErrorCode.UNSUPPORTED_MEDIA, "Unsupported content type",
				request, null, null);
	}

	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	public ResponseEntity<ProblemDetail> handleMethodNotAllowed(HttpRequestMethodNotSupportedException ex,
			HttpServletRequest request) {
		return respond(HttpStatus.METHOD_NOT_ALLOWED, ErrorCode.METHOD_NOT_ALLOWED, "Method not allowed", request, null, null);
	}

	@ExceptionHandler(NoResourceFoundException.class)
	public ResponseEntity<ProblemDetail> handleNotFound(NoResourceFoundException ex, HttpServletRequest request) {
		return respond(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Resource not found", request, null, null);
	}

	@ExceptionHandler(AccessDeniedException.class)
	public ResponseEntity<ProblemDetail> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
		return respond(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "Access denied", request, null, null);
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<ProblemDetail> handleGeneric(Exception ex, HttpServletRequest request) {
		log.error("Unhandled exception on {} {}", request.getMethod(), request.getRequestURI(), ex);
		return respond(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR, "Unexpected error", request, null, null);
	}

	private ResponseEntity<ProblemDetail> respond(HttpStatusCode status, String code, String detail,
			HttpServletRequest request, List<FieldIssue> errors, Long retryAfter) {
		return respond(status, code, detail, request, errors, retryAfter, Map.of());
	}

	private ResponseEntity<ProblemDetail> respond(HttpStatusCode status, String code, String detail,
			HttpServletRequest request, List<FieldIssue> errors, Long retryAfter, Map<String, Object> extra) {
		Map<String, Object> body = ProblemSupport.body(status.value(), code, detail, request.getRequestURI(), errors);
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setTitle((String) body.get("title"));
		problem.setType(URI.create((String) body.get("type")));
		problem.setInstance(URI.create(request.getRequestURI()));
		problem.setProperty("code", code);
		problem.setProperty("errors", body.get("errors"));
		if (body.containsKey("requestId")) {
			problem.setProperty("requestId", body.get("requestId"));
		}
		extra.forEach(problem::setProperty);
		ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
		if (retryAfter != null) {
			builder.header("Retry-After", String.valueOf(retryAfter));
		}
		return builder.body(problem);
	}

	private FieldIssue toIssue(FieldError error) {
		return new FieldIssue(error.getField(), error.getDefaultMessage());
	}
}
