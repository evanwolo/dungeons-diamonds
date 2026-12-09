package com.dugoutsanddragons.controller;

import com.dugoutsanddragons.dto.GameDtos.ConcedeResponse;
import com.dugoutsanddragons.dto.GameDtos.MoveRequest;
import com.dugoutsanddragons.dto.GameDtos.MoveResponse;
import com.dugoutsanddragons.dto.GameDtos.StateView;
import com.dugoutsanddragons.model.ChatMessage;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.service.ChatService;
import com.dugoutsanddragons.service.GameService;

import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/games/{gameId}")
public class GameController {
    private final GameService games;

    private final ChatService chat;

    @GetMapping("/chat")
    public List<ChatMessage> history(
            @PathVariable long gameId, @RequestAttribute("authUser") User user) {
        return chat.recentGameChat(gameId, user.id());
    }

    public GameController(GameService games, ChatService chat) {
        this.chat = chat;
        this.games = games;
    }

    @GetMapping("/state")
    public StateView getState(@PathVariable long gameId, @RequestAttribute("authUser") User user) {
        return games.getState(gameId, user.id());
    }

    @PostMapping("/move")
    public MoveResponse submitMove(
            @PathVariable long gameId,
            @RequestAttribute("authUser") User user,
            @RequestBody MoveRequest request) {
        return games.submitMove(gameId, user.id(), request);
    }

    @PostMapping("/concede")
    public ConcedeResponse concede(
            @PathVariable long gameId, @RequestAttribute("authUser") User user) {
        return games.concede(gameId, user.id());
    }
}
