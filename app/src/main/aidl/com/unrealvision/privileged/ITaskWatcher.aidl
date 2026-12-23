package com.unrealvision.privileged;

/** Hears that the phone's tasks are not what they were; [IPrivilegedService.listTasks] says how they are. */
oneway interface ITaskWatcher {
    void onTasksChanged();
}
