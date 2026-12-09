package com.dugoutsanddragons.controller;

import com.dugoutsanddragons.dto.LobbyDtos.*;
import com.dugoutsanddragons.exception.LobbyException;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.service.LobbyService;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/lobby")
public class LobbyController {
    private final LobbyService lobby;

    public LobbyController(LobbyService lobby) {
        this.lobby = lobby;
    }

    @GetMapping("/state")
    public LobbyState getState(@RequestAttribute("authUser") User user) {
        if (user.activeGameId() != null) {
            throw new LobbyException(
                    LobbyException.Reason.FORBIDDEN,
                    "Players in an active game cannot view the lobby.");
        }
        return lobby.getState(user.id());
    }

    @PostMapping("/challenges")
    @ResponseStatus(HttpStatus.CREATED)
    public ChallengeCreated createChallenge(
            @RequestAttribute("authUser") User user, @RequestBody ChallengeRequest request) {
        return lobby.createChallenge(user.id(), request);
    }

    @PostMapping("/challenges/{challengeId}/respond")
    public ChallengeResponse respondToChallenge(
            @RequestAttribute("authUser") User user,
            @PathVariable long challengeId,
            @RequestBody ResponseRequest request) {
        return lobby.respondToChallenge(user.id(), challengeId, request);
    }
}
