package com.plotline.backend.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.plotline.backend.dto.FriendList;
import com.plotline.backend.dto.RequestList;
import com.plotline.backend.security.CurrentUser;
import com.plotline.backend.service.FriendsService;
import com.plotline.backend.social.DisplayNames;

class FriendsDisplayNamesTest {

    @AfterEach
    void signOut() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static FriendsController controller(FriendsService service) {
        DisplayNames names = mock(DisplayNames.class);
        when(names.lookup(anyCollection())).thenReturn(Map.of("artyneon", "ArtyNeon", "samr", "SamR"));
        FriendsController controller = new FriendsController(service);
        controller.names = names;
        return controller;
    }

    @Test
    @DisplayName("Friends and friend requests come back as people typed their names (lowercase stored), in the same order")
    void namesAsTyped() throws Exception {
        FriendsService service = mock(FriendsService.class);
        when(service.getFriendList("kenny123")).thenReturn(new FriendList("kenny123", new ArrayList<>(List.of("samr", "artyneon", "nobody"))));
        RequestList requests = new RequestList();
        requests.setUsername("kenny123");
        requests.setPendingRequests(new ArrayList<>(List.of("artyneon")));
        when(service.getFriendRequests("Kenny123")).thenReturn(requests);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.ATTRIBUTE, "kenny123");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        FriendsController controller = controller(service);

        // someone with no display name on file keeps the stored name
        assertThat(controller.getFriendList("kenny123").getBody().getFriends()).containsExactly("SamR", "ArtyNeon", "nobody");
        assertThat(controller.getFriendRequests("Kenny123").getBody().getPendingRequests()).containsExactly("ArtyNeon");
    }

    @Test
    @DisplayName("Without the name lookup (or with nothing to look up) the stored names pass through")
    void withoutLookup() {
        FriendsController controller = new FriendsController(mock(FriendsService.class));
        assertThat(controller.shown(List.of("samr"))).containsExactly("samr");
        assertThat(controller(mock(FriendsService.class)).shown(List.of())).isEmpty();
    }
}
