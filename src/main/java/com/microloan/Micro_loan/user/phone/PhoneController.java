package com.microloan.Micro_loan.user.phone;

import java.security.Principal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/users")
public class PhoneController {
    private final PhoneService service;

    PhoneController(PhoneService service) {
        this.service = service;
    }

    public record PhoneInput(String phoneNumber, Boolean discoverable) {}
    public record Visibility(Boolean discoverable) {}
    public record Contacts(List<String> phoneNumbers) {}

    @GetMapping("/phone")
    public PhoneService.Settings settings(Principal actor) {
        return service.settings(actor.getName());
    }

    @PutMapping("/phone")
    public PhoneService.Settings save(Principal actor, @RequestBody PhoneInput input) {
        return service.save(actor.getName(), input.phoneNumber(), input.discoverable());
    }

    @DeleteMapping("/phone")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(Principal actor) {
        service.remove(actor.getName());
    }

    @PatchMapping("/discoverability")
    public PhoneService.Settings visibility(Principal actor, @RequestBody Visibility input) {
        if (input.discoverable() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return service.visibility(actor.getName(), input.discoverable());
    }

    @PostMapping("/contacts/match")
    public List<PhoneService.Match> match(Principal actor, @RequestBody Contacts input) {
        var numbers = input.phoneNumbers();
        if (numbers == null || numbers.size() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Supply up to 500 phone numbers");
        }
        return service.match(actor.getName(), numbers);
    }
}
