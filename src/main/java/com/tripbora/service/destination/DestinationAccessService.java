package com.tripbora.service.destination;

import com.tripbora.model.Destination;
import com.tripbora.repository.destination.DestinationMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DestinationAccessService {
    private final DestinationMapper destinationMapper;

    /** 존재하는 여행지만 열 수 있으며 비공개 여행지는 관리자에게만 허용한다. */
    public void requireAccessible(Long destinationId, boolean administrator) {
        Destination destination = destinationMapper.findById(destinationId);
        if (destination == null || (!destination.isPublicVisible() && !administrator)) {
            throw new DestinationNotFoundException();
        }
    }
}
