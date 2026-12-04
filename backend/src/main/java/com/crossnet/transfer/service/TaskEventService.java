package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.TaskEvent;
import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.repository.TaskEventRepository;
import com.crossnet.transfer.security.CurrentUser;
import org.springframework.stereotype.Service;

@Service
public class TaskEventService {

    private final TaskEventRepository taskEventRepository;

    public TaskEventService(TaskEventRepository taskEventRepository) {
        this.taskEventRepository = taskEventRepository;
    }

    public void recordCurrent(TransferTask task, String eventType, String detail) {
        String actor;
        try {
            actor = CurrentUser.get().getDisplayName();
        } catch (RuntimeException ex) {
            actor = "system";
        }
        record(task, eventType, actor, detail);
    }

    public void record(TransferTask task, String eventType, String actorName, String detail) {
        TaskEvent event = new TaskEvent();
        event.setTask(task);
        event.setEventType(eventType);
        event.setActorName(actorName);
        event.setDetail(detail);
        taskEventRepository.save(event);
    }
}