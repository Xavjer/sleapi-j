/*
 * @(#) EE_APIPX_WaitingCnx_Linux.java
 */

package esa.sle.impl.api.apipx.pxcs.local;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.lang.System.Logger.Level;
import java.lang.System.Logger;

import ccsds.sle.api.isle.exception.HRESULT;
import esa.sle.impl.api.apipx.pxcs.EE_APIPX_Link;
import esa.sle.impl.ifs.gen.EE_Threads;

public class EE_APIPX_LocalWaitingCnx
{
    private static final Logger LOG = System.getLogger(EE_APIPX_LocalWaitingCnx.class.getName());

    private final String ipcAddress;

    private final boolean isDfl;

    private final List<EE_APIPX_Link> eeAPIPXLink;

    private EE_APIPX_LocalServerSocket serverSocket;

    private ConnAcceptingThread connAccTh;

    private final String instanceId;

    /** How long shutdown waits for the receiving thread of each link it disconnected. */
    private static final Duration LINK_THREAD_END = Duration.ofSeconds(5);

    /** How long shutdown waits for the accepting thread, which ends at once when its socket closes. */
    private static final Duration ACCEPTING_THREAD_END = Duration.ofSeconds(5);

    public EE_APIPX_LocalWaitingCnx(String instanceKey, String ipcAddress, boolean isDfl)
    {
    	this.instanceId = instanceKey;
        this.ipcAddress = ipcAddress;
        this.isDfl = isDfl;
        this.eeAPIPXLink = new ArrayList<EE_APIPX_Link>();
        this.serverSocket = null;
    }

    public synchronized HRESULT start()
    {
        HRESULT res = HRESULT.E_FAIL;

        if (this.serverSocket != null)
        {
            return HRESULT.E_FAIL;
        }

        // create and bind the socket
        res = servListen();

        if (res == HRESULT.S_OK)
        {
            // create and start the Connection Acceptance Thread
            this.connAccTh = new ConnAcceptingThread();
            this.connAccTh.start();
        }
        else
        {
            return HRESULT.E_FAIL;
        }

        return HRESULT.S_OK;
    }

    public void shutdown()
    {
        terminateThread();
        // Unlike a TCP server socket, closing a local one closes every socket it accepted. Disconnect
        // the links first, as the accepting thread does for TCP, so that their receiving threads see a
        // requested disconnection rather than reporting a broken link.
        cleanLink(true);

        try
        {
            this.serverSocket.close();
        }
        catch (IOException e)
        {
            // No reason to log
        }

        // The accepting thread ends now and disconnects what it accepted meanwhile. Wait for it, so
        // that nothing of the communication server runs after its shutdown returned.
        if (this.connAccTh != null && !this.connAccTh.isCurrentThread())
        {
            try
            {
                this.connAccTh.join(ACCEPTING_THREAD_END);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        }
    }

    private HRESULT servListen()
    {
        try
        {
            LOG.log(Level.INFO, "Creating and binding the server socket to " + this.ipcAddress);
            this.serverSocket = new EE_APIPX_LocalServerSocket(this.ipcAddress);
        }
        catch (IOException e)
        {
            LOG.log(Level.ERROR, "Cannot create and bind the server socket: " + e.getMessage(), e);
            return HRESULT.E_FAIL;
        }

        return HRESULT.S_OK;
    }

    public HRESULT waitMsg()
    {
        cleanLink(false);
        EE_APIPX_LocalSocket socket = null;
        try
        {
            socket = this.serverSocket.accept();
        }
        catch (IOException e)
        {
            if (this.connAccTh.isRunning)
            {
                LOG.log(Level.ERROR, "Cannot accept connection: " + e.getMessage(), e);
            }
            return HRESULT.E_FAIL;
        }

        // a socket is connected, create a link
        EE_APIPX_Link pLink = new EE_APIPX_LocalLink(this.instanceId, socket, this.isDfl);
        synchronized (this)
        {
            // add the link to the list and create the waiting thread message: shutdown disconnects
            // the links of the list from another thread, and a link without its thread cannot be
            // disconnected
            this.eeAPIPXLink.add(pLink);
            pLink.waitMsg();
        }

        return HRESULT.S_OK;
    }

    public synchronized void cleanLink(boolean forceClose)
    {
        if (forceClose)
        {
            // force the links to be closed, and wait for their receiving threads, so that nothing
            // of a link runs after the communication server shut down (P3.2)
            this.eeAPIPXLink.forEach(EE_APIPX_Link::disconnect);
            try
            {
                for (EE_APIPX_Link link : this.eeAPIPXLink)
                {
                    link.awaitReceivingEnd(LINK_THREAD_END);
                }
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            this.eeAPIPXLink.clear();
            return;
        }
        // a closed link stays until its receiving thread has seen the close
        this.eeAPIPXLink.removeIf(link -> link.isClosed() && link.receivingEnded());
    }

    private void terminateThread()
    {
        this.connAccTh.stopRunning();
    }


    private class ConnAcceptingThread implements Runnable
    {
        private volatile boolean isRunning;

        private final Thread thread = EE_Threads.newThread("SLE EE_APIPX_LocalWaitingCnx.ConnAcceptingThread", this);

        /** Starts the task on its thread. */
        public void start()
        {
            this.thread.start();
        }

        /** Waits for the task to end, at most for the given time; false if it runs on. */
        public boolean join(Duration timeout) throws InterruptedException
        {
            return this.thread.join(timeout);
        }

        public boolean isCurrentThread()
        {
            return this.thread == Thread.currentThread();
        }


        public ConnAcceptingThread()
        {
            this.isRunning = true;
        }

        @Override
        public void run()
        {
            HRESULT res = HRESULT.S_OK;

            // waits for incoming connections
            while (this.isRunning && res == HRESULT.S_OK)
            {
                res = waitMsg();
            }

            cleanLink(true);
        }

        public void stopRunning()
        {
            this.isRunning = false;
        }
    }
}
