package com.dugoutsanddragons.controller;

import com.dugoutsanddragons.dto.ApiError;
import com.dugoutsanddragons.exception.GameAccessException;
import com.dugoutsanddragons.exception.GameFinishedException;
import com.dugoutsanddragons.exception.IllegalCardUsageException;
import com.dugoutsanddragons.exception.InvalidCredentialsException;
import com.dugoutsanddragons.exception.InvalidLoadoutException;
import com.dugoutsanddragons.exception.InvalidNonceException;
import com.dugoutsanddragons.exception.InvalidPhaseActionException;
import com.dugoutsanddragons.exception.LobbyException;
import com.dugoutsanddragons.exception.NotYourTurnException;
import com.dugoutsanddragons.exception.UnauthorizedException;
import com.dugoutsanddragons.exception.UsernameTakenException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(GameAccessException.class)
    public ResponseEntity<ApiError> handleGameAccess(GameAccessException exception) {
        var status =
                exception.reason() == GameAccessException.Reason.NOT_FOUND
                        ? HttpStatus.NOT_FOUND
                        : HttpStatus.FORBIDDEN;
        return ResponseEntity.status(status)
                .body(new ApiError(exception.reason().name(), exception.getMessage()));
    }

    @ExceptionHandler(NotYourTurnException.class)
    public ResponseEntity<ApiError> handleNotYourTurn(NotYourTurnException exception) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(new ApiError("NOT_YOUR_TURN", exception.getMessage()));
    }

    @ExceptionHandler({
        GameFinishedException.class,
        InvalidPhaseActionException.class,
        IllegalCardUsageException.class
    })
    public ResponseEntity<ApiError> handleInvalidGameAction(RuntimeException exception) {
        String code =
                switch (exception) {
                    case GameFinishedException ignored -> "GAME_FINISHED";
                    case InvalidPhaseActionException ignored -> "INVALID_PHASE_ACTION";
                    default -> "ILLEGAL_CARD_USAGE";
                };
        return ResponseEntity.badRequest().body(new ApiError(code, exception.getMessage()));
    }

    @ExceptionHandler(LobbyException.class)
    public ResponseEntity<ApiError> handleLobbyError(LobbyException exception) {
        HttpStatus status =
                switch (exception.reason()) {
                    case SELF_CHALLENGE, VALIDATION_ERROR -> HttpStatus.BAD_REQUEST;
                    case FORBIDDEN -> HttpStatus.FORBIDDEN;
                    case TARGET_UNAVAILABLE, DUPLICATE_CHALLENGE, CHALLENGE_NOT_PENDING ->
                            HttpStatus.CONFLICT;
                };
        return ResponseEntity.status(status)
                .body(new ApiError(exception.reason().name(), exception.getMessage()));
    }

    @ExceptionHandler(InvalidLoadoutException.class)
    public ResponseEntity<ApiError> handleInvalidLoadout(InvalidLoadoutException exception) {
        return ResponseEntity.badRequest()
                .body(new ApiError("INVALID_LOADOUT", exception.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleUnreadableBody(
            HttpMessageNotReadableException exception, HttpServletRequest request) {
        if ("PUT".equals(request.getMethod())
                && (request.getContextPath() + "/api/loadout").equals(request.getRequestURI())) {
            return handleInvalidLoadout(
                    new InvalidLoadoutException("The loadout body is invalid."));
        }
        return ResponseEntity.badRequest()
                .body(new ApiError("VALIDATION_ERROR", "Request body is invalid."));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiError("VALIDATION_ERROR", "Request validation failed."));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiError> handleConstraintViolation(
            ConstraintViolationException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiError("VALIDATION_ERROR", "Request validation failed."));
    }

    @ExceptionHandler(InvalidNonceException.class)
    public ResponseEntity<ApiError> handleInvalidNonce(InvalidNonceException exception) {
        return ResponseEntity.badRequest()
                .body(new ApiError("INVALID_NONCE", exception.getMessage()));
    }

    @ExceptionHandler(UsernameTakenException.class)
    public ResponseEntity<ApiError> handleUsernameTaken(UsernameTakenException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ApiError("USERNAME_TAKEN", exception.getMessage()));
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<ApiError> handleInvalidCredentials(
            InvalidCredentialsException exception) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new ApiError("INVALID_CREDENTIALS", exception.getMessage()));
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ApiError> handleUnauthorized(UnauthorizedException exception) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new ApiError("UNAUTHORIZED", exception.getMessage()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception exception) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ApiError("INTERNAL_ERROR", "An unexpected server error occurred."));
    }
}
