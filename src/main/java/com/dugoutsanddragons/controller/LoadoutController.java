package com.dugoutsanddragons.controller;

import com.dugoutsanddragons.dto.CardDtos.LoadoutRequest;
import com.dugoutsanddragons.dto.CardDtos.LoadoutResponse;
import com.dugoutsanddragons.dto.CardDtos.OwnedCard;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.service.LoadoutService;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
public class LoadoutController {
    private final LoadoutService loadouts;

    public LoadoutController(LoadoutService loadouts) {
        this.loadouts = loadouts;
    }

    @GetMapping("/api/cards")
    public List<OwnedCard> getCards(@RequestAttribute("authUser") User user) {
        return loadouts.getCards(user.id());
    }

    @GetMapping("/api/loadout")
    public LoadoutResponse getLoadout(@RequestAttribute("authUser") User user) {
        return loadouts.getLoadout(user.id());
    }

    @PutMapping("/api/loadout")
    public LoadoutResponse updateLoadout(@RequestAttribute("authUser") User user, @RequestBody LoadoutRequest request) {
        return loadouts.updateLoadout(user.id(), request);
    }
}
